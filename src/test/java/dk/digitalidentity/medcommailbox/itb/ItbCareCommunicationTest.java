package dk.digitalidentity.medcommailbox.itb;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.mapper.FhirCareCommunicationMapper;
import dk.digitalidentity.medcommailbox.model.entity.Binary;
import dk.digitalidentity.medcommailbox.model.entity.BinaryMessage;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import dk.digitalidentity.medcommailbox.model.entity.enums.CareCommunicationCategory;
import dk.digitalidentity.medcommailbox.model.entity.enums.EpisodeOfCareStatusCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReferenceType;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.MessageHeader;
import org.hl7.fhir.r4.model.Organization;
import org.junit.jupiter.api.BeforeAll;

import static dk.digitalidentity.medcommailbox.util.UuidDash.removeDashes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledIf;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The {@code cc-send-suite} test cases: we compose a CareCommunication and ITB judges it.
 * <p>
 * The mirror of {@link ItbAcknowledgementTest}. These test cases hand out no data — the instructions
 * say only what kind of message to send — so the content is ours to choose, and the message comes out
 * of the application's own send path via {@link ProductionSendFlow}.
 * <p>
 * Skipped unless ITB is configured on this machine. Needs JDK 21.
 */
@EnabledIf("dk.digitalidentity.medcommailbox.itb.ItbConfig#isConfigured")
class ItbCareCommunicationTest {

	private static final FhirContext FHIR = FhirContext.forR4();

	/**
	 * Only here to read the messages ITB hands out, in whichever serialisation they arrive in.
	 * {@link FhirCareCommunicationMapper} is a mapper, but bundle parsing lives on its base class.
	 */
	private static final FhirCareCommunicationMapper PARSER = new FhirCareCommunicationMapper(FHIR);

	private static ItbConfig config;
	private static ItbTestCaseRunner runner;
	private static ProductionSendFlow sendFlow;

	@BeforeAll
	static void setUp() {
		config = ItbConfig.loadOrNull();
		runner = new ItbTestCaseRunner(new ItbClient(config.baseUrl(), config.apiKey()));
		sendFlow = new ProductionSendFlow(FHIR, config.sender());
	}

	/**
	 * Use Case S1: send a new message.
	 */
	@Test
	void sendNewMessage() {
		runner.run("cc-usecase-s1-01-test", instructions -> sendFlow.send(newMessage(), config.sender()));
	}

	/**
	 * Use Case S1.A2 + S1.A4: category "Andet" with a topic.
	 * <p>
	 * The protocol pairs the two because they belong together — {@code other} says nothing on its
	 * own, so the topic is what tells the receiver what the message is about.
	 */
	@Test
	void sendNewMessageWithCategoryOtherAndTopic() {
		Mail mail = newMessage();
		mail.setCategory(CareCommunicationCategory.OTHER);
		mail.setSubject("Aftale om hjemmebesøg");
		runner.run("cc-usecase-s1a2-01-test", instructions -> sendFlow.send(mail, config.sender()));
	}

	/**
	 * Use Case S1.A4: a topic.
	 * <p>
	 * ITB asserts {@code category.coding.code = 'other'} here too, so the topic is not tested on its
	 * own — the case is the same pairing as S1.A2, which is how the protocol groups them in
	 * section 3.3.1.
	 */
	@Test
	void sendNewMessageWithTopic() {
		Mail mail = newMessage();
		mail.setCategory(CareCommunicationCategory.OTHER);
		mail.setSubject("Opfølgning på blodprøvesvar");
		runner.run("cc-usecase-s1a4-01-test", instructions -> sendFlow.send(mail, config.sender()));
	}

	/**
	 * Use Case S1.A5: priority.
	 * <p>
	 * The mapper only emits a priority for category {@code regarding-referral}, which is the pairing
	 * the protocol itself uses in section 3.3.2.
	 */
	@Test
	void sendNewMessageWithPriority() {
		Mail mail = newMessage();
		mail.setCategory(CareCommunicationCategory.REGARDING_REFERRAL);
		mail.setSubject("Henvisning til udredning");
		mail.setHighPriority(true);
		runner.run("cc-usecase-s1a5-01-test", instructions -> sendFlow.send(mail, config.sender()));
	}

	/**
	 * The technical test cases hand out no more than "New message" either, so they judge the bundle
	 * itself rather than a use case.
	 */
	@Test
	void technicalNewMessage() {
		runner.run("cc-technical-02-test", instructions -> sendFlow.send(newMessage(), config.sender()));
	}

	/**
	 * Use Case S2.A4: reply to your own most recently sent message.
	 * <p>
	 * {@code cc-usecase-s2-02} hands out no message to reply to, only "New message" — because the
	 * message to reply to is the one we are about to send. It takes that on one endpoint and then
	 * announces a second pair for the reply, so the whole test case is two exchanges. Nothing in the
	 * instructions says so; a one-exchange run simply never gets a verdict.
	 * <p>
	 * The reply stays with the same counterparty: we are continuing our own thread, not answering
	 * somebody, so the recipient is who we wrote to rather than who wrote to us.
	 */
	@Test
	void replyToOwnMessage() {
		AtomicReference<String> sent = new AtomicReference<>();
		runner.run("cc-usecase-s2-02-test", List.of(
				instructions -> {
					sent.set(sendFlow.send(newMessage(), config.sender()));
					return sent.get();
				},
				instructions -> sendFlow.send(replyTo(sent.get(), recipient()), config.sender())));
	}

	/**
	 * {@code cc-technical-03-test} asserts {@code Patient.identifier.system != 'urn:oid:1.2.208.176.1.2'}
	 * — the patient must be identified by something other than a CPR number, which is what the
	 * replacement identifier is for.
	 * <p>
	 * The value has to be a well-formed X-eCPR, not merely a non-CPR string: dk-core constrains it to
	 * {@code DDMMYY} followed by 1 or 7, two capitals and a digit. A CPR-shaped value fails the
	 * {@code x-ecpr} constraint, and Patient then misses its profile, which cascades into every
	 * reference pointing at it.
	 */
	@Test
	void technicalNewMessageForPatientWithoutCpr() {
		Mail mail = newMessage();
		mail.getPatient().setCpr("0705921AB3");
		mail.getPatient().setAlternativeIdentifier(true);
		runner.run("cc-technical-03-test", instructions -> sendFlow.send(mail, config.sender()));
	}

	/**
	 * Use Case S1.A1: a new message with an attached file.
	 * <p>
	 * The nine test cases are nine different attachments, and the instructions say so nowhere — each
	 * one's assertion is what tells you. Six pin {@code contentType}, which our mapper derives from the
	 * filename, so those are a matter of naming the file. {@code -08} wants more than one file with
	 * data, {@code -09} wants the attachment to say when it was created and who attached it.
	 * <p>
	 * {@code -07} is the odd one: it asserts {@code Attachment.url} is non-empty, meaning the document
	 * is offered by link rather than carried inline. It has its own test below.
	 */
	@ParameterizedTest
	@CsvSource({
			"cc-usecase-s1a1-01-test, henvisning.pdf",
			"cc-usecase-s1a1-02-test, skanning.png",
			"cc-usecase-s1a1-03-test, skanning.bmp",
			"cc-usecase-s1a1-04-test, foto.jpg",
			"cc-usecase-s1a1-05-test, roentgen.tif",
			"cc-usecase-s1a1-06-test, forloeb.gif",
			"cc-usecase-s1a1-09-test, journalnotat.pdf",
	})
	void sendNewMessageWithAttachment(String testCase, String filename) {
		runner.run(testCase, instructions ->
				sendFlow.send(withAttachment(newMessage(), filename), config.sender()));
	}

	/**
	 * {@code cc-usecase-s1a1-07} asserts {@code Attachment.url} is non-empty: a document offered by
	 * link. MedCom messages carry that as a URL reference, which we used to drop on conversion.
	 */
	@Test
	void sendNewMessageWithLinkedDocument() {
		runner.run("cc-usecase-s1a1-07-test", instructions ->
				sendFlow.send(withLink(newMessage()), config.sender()));
	}

	/** {@code cc-usecase-s1a1-08} asserts more than one attachment carries data. */
	@Test
	void sendNewMessageWithSeveralAttachments() {
		runner.run("cc-usecase-s1a1-08-test", instructions -> sendFlow.send(
				withAttachment(withAttachment(newMessage(), "henvisning.pdf"), "skanning.png"), config.sender()));
	}

	/**
	 * Use Case S2.A2 and S3.A2: change the category and topic while replying or forwarding.
	 * <p>
	 * The mapper used to carry the thread's over unconditionally, so what the sender changed in the
	 * draft never left the building.
	 */
	@ParameterizedTest
	@ValueSource(strings = {"cc-usecase-s2a2-01-test", "cc-usecase-s2a2-02-test"})
	void replyChangingCategoryAndTopic(String testCase) {
		runner.run(testCase, instructions -> {
			Mail reply = replyTo(handedOutMessage(instructions));
			reply.setCategory(CareCommunicationCategory.NURSING);
			reply.setSubject("Ændret emne ved svar");
			return sendFlow.send(reply, config.sender());
		});
	}

	@ParameterizedTest
	@ValueSource(strings = {"cc-usecase-s3a2-01-test", "cc-usecase-s3a2-02-test"})
	void forwardChangingCategoryAndTopic(String testCase) {
		runner.run(testCase, instructions -> {
			Mail forward = forwardOf(handedOutMessage(instructions));
			forward.setCategory(CareCommunicationCategory.NURSING);
			forward.setSubject("Ændret emne ved videresendelse");
			return sendFlow.send(forward, config.sender());
		});
	}

	/** Use Case S2.A1: reply with an attached file. */
	@ParameterizedTest
	@ValueSource(strings = {"cc-usecase-s2a1-01-test", "cc-usecase-s2a1-02-test"})
	void replyWithAttachment(String testCase) {
		runner.run(testCase, instructions -> sendFlow.send(
				withAttachment(replyTo(handedOutMessage(instructions)), "svarbilag.pdf"), config.sender()));
	}

	// ── Reply and forward ───────────────────────────────────────────────────

	/**
	 * Use Case S2: reply to a CareCommunication.
	 * <p>
	 * {@code cc-technical-04} hands its message out as JSON where the others use XML, and both it and
	 * {@code -06} want the care episode to survive the reply. {@code -05} wants the reply to carry both
	 * a specific recipient and a specific sender.
	 */
	@ParameterizedTest
	@ValueSource(strings = {"cc-usecase-s2-01-test", "cc-usecase-s2-03-test",
			"cc-technical-04-test", "cc-technical-05-test", "cc-technical-06-test"})
	void replyToMessage(String testCase) {
		runner.run(testCase, instructions ->
				sendFlow.send(replyTo(handedOutMessage(instructions)), config.sender()));
	}

	/**
	 * Use Case S3: forward a CareCommunication.
	 * <p>
	 * S3.A1 is "forward with attached files". For {@code cc-usecase-s3a1-01} the file is the one already
	 * in the message being forwarded — it asserts exactly one attachment carries data, so adding one of
	 * our own would break it. {@code -02} is the opposite and has its own test below.
	 * <p>
	 * S3.A3, "forward a specific part of a thread", is not here: {@code cc-usecase-s3a3-01} expects
	 * two payloads where we send all three, because we forward the whole thread and have no way to
	 * choose. The protocol marks that use case optional.
	 */
	@ParameterizedTest
	@ValueSource(strings = {"cc-usecase-s3-01-test", "cc-usecase-s3a1-01-test"})
	void forwardMessage(String testCase) {
		runner.run(testCase, instructions ->
				sendFlow.send(forwardOf(handedOutMessage(instructions)), config.sender()));
	}

	/**
	 * {@code cc-usecase-s3a1-02} wants five payloads and three files carrying data, where the message
	 * handed out has two payloads and one file: the forwarder adds two files of their own on top of
	 * what the thread already holds.
	 */
	@Test
	void forwardWithAddedAttachments() {
		runner.run("cc-usecase-s3a1-02-test", instructions -> {
			Mail forward = forwardOf(handedOutMessage(instructions));
			withAttachment(forward, "supplement.pdf");
			withAttachment(forward, "maaleark.png");
			return sendFlow.send(forward, config.sender());
		});
	}

	private static String handedOutMessage(ItbTestCaseRunner.Instructions instructions) {
		return instructions.message().orElseThrow(() -> new AssertionError(
				"This test case is supposed to hand out a CareCommunication to act on, but the "
						+ "instructions carried none: " + instructions.all()));
	}

	/**
	 * The state the application would be in had it received this message: the bundle in the MedCom
	 * log, and a Mail pointing at it.
	 * <p>
	 * The real flow looks the bundle up by envelope and letter identifier, so the stand-in Mail has to
	 * carry the pair the stub is keyed on. Which values they are does not matter — both sides are ours
	 * — so they are taken from the bundle itself to keep the evidence readable.
	 */
	private static Mail asReceived(String bundleXml) {
		Bundle bundle = PARSER.parseBundle(bundleXml);
		Mail received = new Mail();
		received.setEnvelopeIdentifier(bundle.getIdElement().getIdPart());
		received.setLetterIdentifier(messageHeaderOf(bundle).getIdElement().getIdPart());
		sendFlow.withPreviousMessage(received, bundleXml);
		return received;
	}

	/**
	 * A reply goes back to whoever sent the message, so the recipient is read out of the bundle rather
	 * than chosen here. Category and topic are the thread's and are carried over by the mapper.
	 */
	private static Mail replyTo(String bundleXml) {
		return replyTo(bundleXml, originalSender(bundleXml));
	}

	private static Mail replyTo(String bundleXml, Recipient recipient) {
		Mail reply = newMessage();
		reply.setAnswerTo(asReceived(bundleXml));
		reply.setSubject(null);
		reply.setCategory(null);
		reply.setContent("Vi har modtaget jeres henvendelse og svarer hermed.");
		reply.setRecipient(recipient);
		return reply;
	}

	/** A forward goes to a third party, so the recipient is ours to choose. */
	private static Mail forwardOf(String bundleXml) {
		Mail forward = newMessage();
		forward.setForwardedFrom(asReceived(bundleXml));
		forward.setSubject(null);
		forward.setCategory(null);
		forward.setContent("Videresendes til rette modtager.");
		return forward;
	}

	/** The organisation the handed-out message came from, as somebody we can address. */
	private static Recipient originalSender(String bundleXml) {
		Bundle bundle = PARSER.parseBundle(bundleXml);
		// Resolve through the mapper rather than by matching the reference string: a suffix match would
		// also accept an unrelated organisation whose id merely ends the same way, and it assumes a
		// literal reference where a sender may be named by identifier alone.
		org.hl7.fhir.r4.model.Reference senderReference = messageHeaderOf(bundle).getSender();
		Organization sender = PARSER.findReferenced(bundle, senderReference, Organization.class)
				.orElseThrow(() -> new AssertionError(
						"The handed-out message names " + senderReference.getReference() + " as its sender, "
								+ "but no such Organization is in the bundle"));

		Recipient recipient = new Recipient();
		recipient.setEanIdentifier(identifierValue(sender, "https://www.gs1.org/gln"));
		recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
		recipient.setIdentifier(identifierValue(sender, "urn:oid:1.2.208.176.1.1"));
		recipient.setShortOrganisationName(sender.getName());
		recipient.setFullOrganisationName(sender.getName());
		return recipient;
	}

	private static String identifierValue(Organization organization, String system) {
		return organization.getIdentifier().stream()
				.filter(identifier -> system.equals(identifier.getSystem()))
				.map(org.hl7.fhir.r4.model.Identifier::getValue)
				.findFirst()
				.orElseThrow(() -> new AssertionError(
						"The sending organisation carries no " + system + " identifier"));
	}

	private static MessageHeader messageHeaderOf(Bundle bundle) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(MessageHeader.class::isInstance)
				.map(MessageHeader.class::cast)
				.findFirst()
				.orElseThrow(() -> new AssertionError("The handed-out bundle holds no MessageHeader"));
	}

	/**
	 * Attaches a file to a draft, the way the application carries one: a Binary holding the S3 key the
	 * bytes live under, and a BIN reference naming the file. The two are tied together by the Binary's
	 * identifier with its dashes removed, which is the key the send path looks the bytes up by.
	 */
	private static Mail withAttachment(Mail mail, String filename) {
		String binaryIdentifier = UUID.randomUUID().toString();
		String s3Key = "itb/" + binaryIdentifier;

		Binary binary = new Binary();
		binary.setIdentifier(binaryIdentifier);
		binary.setS3FileKey(s3Key);
		// Append rather than replace: a draft can carry more than one file, and the send path looks
		// them all up through this one BinaryMessage.
		if (mail.getBinaryMessage() == null) {
			mail.setBinaryMessage(new BinaryMessage());
		}
		mail.getBinaryMessage().getBinaries().add(binary);

		Reference reference = new Reference();
		reference.setReferenceType(ReferenceType.BIN);
		reference.setObjectIdentifier(removeDashes(binaryIdentifier));
		reference.setFilename(filename);
		mail.getReferences().add(reference);

		sendFlow.withStoredAttachment(s3Key, PDF);
		return mail;
	}

	/** A document the message points at rather than carries. */
	private static Mail withLink(Mail mail) {
		Reference link = new Reference();
		link.setReferenceType(ReferenceType.URL);
		link.setReferenceUrl("https://www.sundhed.dk/borger/patienthaandbogen/");
		link.setReferenceDescription("Patienthåndbogen");
		link.setMail(mail);
		mail.getReferences().add(link);
		return mail;
	}

	/** Small but structurally real, so nothing downstream trips over a file that is not a PDF. */
	private static final byte[] PDF = ("""
			%PDF-1.4
			1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj
			2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj
			3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] >> endobj
			trailer << /Root 1 0 R >>
			%%EOF
			""").getBytes(StandardCharsets.UTF_8);

	// ── Test data ───────────────────────────────────────────────────────────

	/**
	 * A message with everything the send protocol asks a new CareCommunication to carry: category,
	 * topic, message text, and a signature — author name, role and phone.
	 */
	private static Mail newMessage() {
		Mail mail = new Mail();
		mail.setSubject("Forespørgsel på seneste resultater");
		mail.setContent("Kan I oplyse de seneste blodprøvesvar for borgeren?");
		mail.setCategory(CareCommunicationCategory.EXAMINATION_RESULTS);
		mail.setHighPriority(false);
		mail.setFolder(Folder.SENT);
		mail.setDraft(false);
		mail.setSent(LocalDateTime.now());
		mail.setReferences(new ArrayList<>());
		mail.setAuthorName("Anna Larsen");
		mail.setAuthorRole(PractitionerRoleCode.SYGEPLEJERSKE);
		mail.setAuthorPhone("12345678");
		mail.setPatient(patient());
		mail.setRecipient(recipient());
		return mail;
	}

	private static Patient patient() {
		Patient patient = new Patient();
		patient.setCpr("2509479989");
		patient.setName("Bruno Elmer");
		patient.setAlternativeIdentifier(false);
		patient.setEpisodeOfCareStatusCode(EpisodeOfCareStatusCode.inaktiv);
		return patient;
	}

	/** Somebody to send to. ITB is the counterparty; the organisation is a MedCom test value. */
	private static Recipient recipient() {
		Recipient recipient = new Recipient();
		recipient.setEanIdentifier("5790002619861");
		recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
		recipient.setIdentifier("1257551000016006");
		recipient.setShortOrganisationName("Bispebjerg Lægehus");
		recipient.setFullOrganisationName("Bispebjerg Lægehus");
		return recipient;
	}

}
