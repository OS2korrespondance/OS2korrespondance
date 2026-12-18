package dk.digitalidentity.medcommailbox.service;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.enums.MessageFormat;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReceiptType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** One test per step of the Acknowledgement Receive protocol, asserting its "expected result" column. */
class AcknowledgementReceiveTest {

	/** Every fixture answers this message, so the ordering and duplicate steps run as a sequence. */
	private static final String ORIGINAL_MESSAGE_ID = "7ed8da8d-fd74-4948-bc92-924842b30adf";

	private static FhirContext fhirContext;
	private AcknowledgementReceiveFlow flow;

	@BeforeAll
	static void createContext() {
		fhirContext = FhirContext.forR4();
	}

	@BeforeEach
	void setUp() {
		flow = new AcknowledgementReceiveFlow(fhirContext);
		flow.weSentMessage(ORIGINAL_MESSAGE_ID, new String(read("sent-carecommunication.xml"), StandardCharsets.UTF_8));
	}

	// ── 3.3.1 Receive an acknowledgement of the type [ACK AA] ───────────────

	@Test
	@DisplayName("3.3.1.1-3.3.1.3: an [ACK AA] is loaded and linked to the message it answers")
	void positiveAcknowledgementIsLoadedAndLinked() {
		deliver("Bundle-Ack-3.3.1.1-A-AA.json");

		MedcomLog linked = requireLog();
		assertThat(linked.getReceiptType()).isEqualTo(ReceiptType.POSITIVE);
		assertThat(linked.getEnvelopeIdentifier()).isEqualTo(ORIGINAL_MESSAGE_ID);
		assertThat(linked.getMessageFormat()).isEqualTo(MessageFormat.FHIR);
		assertThat(linked.getReceiptTts()).as("the time the acknowledgement was processed").isNotNull();
		assertThat(linked.getReceiptXml()).as("the acknowledgement is stored, not just its verdict").isNotBlank();
	}

	// ── 3.3.2 Receive an acknowledgement of the type [ACK AE] ───────────────

	@Test
	@DisplayName("3.3.2.1-3.3.2.4: an [ACK AE] is loaded, linked, and carries the reason")
	void negativeAcknowledgementIsLoadedAndLinked() {
		deliver("Bundle-Ack-3.3.2.1-A-AE.xml");

		MedcomLog linked = requireLog();
		assertThat(linked.getReceiptType()).isEqualTo(ReceiptType.NEGATIVE);
		assertThat(linked.getEnvelopeIdentifier()).isEqualTo(ORIGINAL_MESSAGE_ID);
		assertThat(linked.getNegativeReceiptReason())
				.as("3.3.2.3 asks the user to be told what was wrong, so the reason must survive")
				.isNotBlank();
	}

	@Test
	@DisplayName("3.3.2.3: the user is notified that the sent message contained invalid content")
	void negativeAcknowledgementNotifiesTheUser() {
		deliver("Bundle-Ack-3.3.2.1-A-AE.xml");

		assertThat(flow.publishedEvents())
				.as("a negative acknowledgement must reach the user, not only the log")
				.isNotEmpty();
	}

	// ── 3.3.3 Receive an acknowledgement of the type [ACK AR] ───────────────

	@Test
	@DisplayName("3.3.3.1: an [ACK AR] is loaded successfully")
	void transientErrorAcknowledgementIsLoaded() {
		deliver("Bundle-Ack-3.3.3.1-A-AR.xml");

		assertThat(requireLog().getReceiptType())
				.as("an AR is a temporary failure at the receiver, not a rejection of the message")
				.isEqualTo(ReceiptType.TRANSIENT);
	}

	@Test
	@DisplayName("3.3.3.3: an [ACK AA] arriving after an [ACK AR] is the one shown")
	void positiveAfterTransientErrorWins() {
		deliver("Bundle-Ack-3.3.3.1-A-AR.xml");
		deliver("Bundle-Ack-3.3.3.3-A-AA.json");

		assertThat(requireLog().getReceiptType())
				.as("the protocol asks for the latest received acknowledgement")
				.isEqualTo(ReceiptType.POSITIVE);
	}

	@Test
	@DisplayName("3.3.3.4-3.3.3.6: an [ACK AE] arriving after an [ACK AR] is the one shown")
	void negativeAfterTransientErrorWins() {
		deliver("Bundle-Ack-3.3.3.4-A-AR.xml");
		deliver("Bundle-Ack-3.3.3.6-A-AE.json");

		assertThat(requireLog().getReceiptType())
				.as("the protocol asks for the latest received acknowledgement")
				.isEqualTo(ReceiptType.NEGATIVE);
	}

	@Test
	@DisplayName("3.3.3.1: loading an [ACK AR] sends the original message again")
	void transientErrorResendsTheOriginalMessage() {
		deliver("Bundle-Ack-3.3.3.1-A-AR.xml");

		assertThat(flow.dispatched()).hasSize(1);
		String resent = flow.dispatched().getFirst();
		assertThat(bundleId(resent))
				.as("MR7.R: a resent message carries a new envelope id")
				.isNotEqualTo("R-Tek-C-5d29cc7d-dcf7-4b50-81b1-a8d971973ff6");
		assertThat(resent)
				.as("but stays the same message, or the receiver cannot recognise the duplicate")
				.contains("53f20992-c926-466a-b5f5-ac6f80fc88d6");
		assertThat(resent)
				.as("MR7.R also asks for new timestamps on the bundle and on our own Provenance")
				.doesNotContain("<timestamp value=\"2024-11-08T08:00:00")
				.doesNotContain("<recorded value=\"2024-11-08T08:00:00")
				.doesNotContain("<occurredDateTime value=\"2024-11-08T08:00:00");
	}

	@Test
	@DisplayName("A message is not resent forever if the receiver keeps answering [ACK AR]")
	void resendingStopsAtTheCap() {
		for (int attempt = 0; attempt < 5; attempt++) {
			flow.deliver("ar-" + attempt + ".xml", read("Bundle-Ack-3.3.3.1-A-AR.xml"));
		}

		// Governance 020 tillader højst 2, protokoltrin 3.3.4.1 højst 3 — begge er øvre grænser.
		assertThat(flow.dispatched()).hasSize(2);
	}

	// ── 3.4 General requirements ────────────────────────────────────────────

	@Test
	@DisplayName("3.4.1: the SUT does not acknowledge an acknowledgement")
	void acknowledgementIsNotItselfAcknowledged() {
		deliver("Bundle-Ack-3.4.1-A-AA.xml");

		assertThat(flow.dispatched())
				.as("an acknowledgement of an acknowledgement would loop between the two systems")
				.isEmpty();
	}

	@Test
	@DisplayName("3.4.2: a duplicate acknowledgement leaves the first verdict standing and is kept on its own")
	void duplicateAcknowledgementReactsOnTheFirst() {
		deliver("Bundle-Ack-3.4.2-A-AA.json");
		MedcomLog afterFirst = requireLog();
		ReceiptType firstVerdict = afterFirst.getReceiptType();

		flow.deliver("Bundle-Ack-3.4.2-A-AA-igen.json", read("Bundle-Ack-3.4.2-A-AA.json"));

		assertThat(requireLog().getReceiptType())
				.as("the protocol asks the SUT to react on the first received acknowledgement")
				.isEqualTo(firstVerdict);
		assertThat(flow.receivedReceiptsFor(ORIGINAL_MESSAGE_ID))
				.as("MedCom: the second must be visible as its own row, not overwrite the first")
				.containsExactly(ReceiptType.POSITIVE, ReceiptType.POSITIVE);
	}

	@Test
	@DisplayName("3.4.2: an acknowledgement after a negative one leaves the message rejected but is kept on its own")
	void acknowledgementAfterNegativeIsKept() {
		deliver("Bundle-Ack-3.3.2.1-A-AE.xml");
		deliver("Bundle-Ack-3.4.1-A-AA.xml");

		assertThat(requireLog().getReceiptType()).isEqualTo(ReceiptType.NEGATIVE);
		assertThat(flow.receivedReceiptsFor(ORIGINAL_MESSAGE_ID)).containsExactly(ReceiptType.NEGATIVE, ReceiptType.POSITIVE);
		assertThat(flow.failedKeys()).as("uden mærket læses filen og gemmes rækken igen ved hver kørsel")
				.anyMatch(key -> key.endsWith("Bundle-Ack-3.4.1-A-AA.xml"));
	}

	@Test
	@DisplayName("3.4.3 and 3.4.4: acknowledgements load in both XML and JSON")
	void bothSerialisationsLoad() {
		deliver("Bundle-Ack-3.4.4-A-AE.xml");
		assertThat(logFor()).as("XML").isPresent();

		setUp();
		deliver("Bundle-Ack-3.3.1.1-A-AA.json");
		assertThat(logFor()).as("JSON").isPresent();
	}

	@Test
	@DisplayName("3.3.1.3: the acknowledgement reaches the mail the user looks at, not only the log")
	void acknowledgementReachesTheMail() {
		deliver("Bundle-Ack-3.3.2.1-A-AE.xml");

		assertThat(flow.savedMails())
				.as("a receiver must claim the receipt and mark the mail, or the user never sees the verdict")
				.isNotEmpty();
		assertThat(flow.savedMails().getFirst().isReceivedNegativeReceipt()).isTrue();
	}

	@Test
	@DisplayName("A processed acknowledgement is cleaned up, not left behind as a failed file")
	void processedAcknowledgementIsCleanedUp() {
		deliver("Bundle-Ack-3.3.1.1-A-AA.json");

		assertThat(flow.failedKeys())
				.as("marking a correctly processed acknowledgement as failed would leave it in S3 forever")
				.isEmpty();
		assertThat(flow.deletedKeys()).isNotEmpty();
	}

	// ── Helpers ─────────────────────────────────────────────────────────────

	private void deliver(String fileName) {
		flow.deliver(fileName, read(fileName));
	}

	private Optional<MedcomLog> logFor() {
		return flow.logFor(ORIGINAL_MESSAGE_ID);
	}

	private MedcomLog requireLog() {
		return logFor().orElseThrow(() -> new AssertionError(
				"No log was linked to " + ORIGINAL_MESSAGE_ID + " — the acknowledgement was not loaded at all"));
	}

	private static String bundleId(String bundleXml) {
		Matcher matcher = Pattern.compile("<id value=\"([^\"]+)\"").matcher(bundleXml);
		return matcher.find() ? matcher.group(1) : null;
	}

	private static byte[] read(String fileName) {
		String path = "fixtures/acknowledgement-receive/" + fileName;
		try (InputStream in = AcknowledgementReceiveTest.class.getClassLoader().getResourceAsStream(path)) {
			if (in == null) {
				throw new IllegalStateException("Missing fixture " + path);
			}
			return in.readAllBytes();
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}
}
