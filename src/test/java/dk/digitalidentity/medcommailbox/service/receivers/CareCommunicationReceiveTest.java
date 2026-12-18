package dk.digitalidentity.medcommailbox.service.receivers;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.model.entity.enums.MessageKind;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Ét trin ad gangen fra CareCommunication Receive-protokollen, afprøvet med MedComs egne eksempler. */
class CareCommunicationReceiveTest {

	private static FhirContext fhirContext;
	private CareCommunicationReceiveFlow flow;

	@BeforeAll
	static void createContext() {
		fhirContext = FhirContext.forR4();
	}

	@BeforeEach
	void setUp() {
		flow = new CareCommunicationReceiveFlow(fhirContext, true);
	}

	@Test
	@DisplayName("3.1.1.1 og 3.2.6.2: en ny besked indlæses og kvitteres positivt")
	void newMessageIsLoadedAndAcknowledged() {
		deliver("besked-med-bilag.json");

		assertThat(flow.savedMails()).hasSize(1);
		assertThat(flow.positiveAcknowledgements()).hasSize(1);
		assertThat(flow.negativeAcknowledgements()).isEmpty();
	}

	@Test
	@DisplayName("3.1.1.5-3.1.1.7: bilagene kan hentes af brugeren")
	void attachmentsAreAvailableToTheUser() {
		deliver("besked-med-bilag.json");

		assertThat(flow.binaryMessages())
				.as("uden en BinaryMessage siger visningen at filerne ikke er modtaget, og hentning fejler")
				.hasSize(1);
		assertThat(flow.binaryMessages().getFirst().getBinaries())
				.allSatisfy(binary -> {
					assertThat(binary.getS3FileKey()).isNotBlank();
					assertThat(binary.getIdentifier()).isNotBlank();
				})
				.isNotEmpty();
	}

	@Test
	@DisplayName("3.1.2.1 og 3.1.3.1: et svar og en videresendt besked indlæses og kvitteres")
	void replyAndForwardAreLoadedAndAcknowledged() {
		deliver("svar-paa-besked.xml");
		deliver("videresendt-besked.json");

		assertThat(flow.savedMails()).hasSize(2);
		assertThat(flow.positiveAcknowledgements()).hasSize(2);
		assertThat(flow.negativeAcknowledgements()).isEmpty();
	}

	@Test
	@DisplayName("3.1.1.2, 3.1.2.2 og 3.1.3.2: ny, svar og videresendt kan skelnes")
	void theKindOfMessageIsRecognised() {
		flow.deliver("besked-med-bilag.json", read("besked-med-bilag.json"));
		flow.deliver("svar-paa-besked.xml", read("svar-paa-besked.xml"));
		flow.deliver("videresendt-besked.json", read("videresendt-besked.json"));

		assertThat(flow.savedMails())
				.extracting(mail -> mail.getMessageKind())
				.as("uden det kan brugeren kun se arten ved at åbne beskeden og tælle afsnit")
				.containsExactly(MessageKind.NEW, MessageKind.REPLY, MessageKind.FORWARD);
	}

	@Test
	@DisplayName("3.2.7: samme besked igen — én besked, men kvittering begge gange")
	void duplicateWithSameBundleIdIsIgnoredButAcknowledged() {
		deliver("duplicate-first.json");
		deliver("duplicate-first.json");

		assertThat(flow.savedMails())
				.as("brugeren må ikke få den samme besked to gange")
				.hasSize(1);
		assertThat(flow.positiveAcknowledgements())
				.as("afsenderen skal have svar begge gange, også på dubletten")
				.hasSize(2);
	}

	@Test
	@DisplayName("3.2.8: gensendelse med nyt Bundle.id er stadig en dublet")
	void duplicateWithNewBundleIdIsIgnoredButAcknowledged() {
		deliver("duplicate-first.json");
		deliver("duplicate-resent.xml");

		assertThat(flow.savedMails()).hasSize(1);
		assertThat(flow.positiveAcknowledgements()).hasSize(2);
	}

	@Test
	@DisplayName("3.2.9: en besked uden kategori afvises — også som dublet")
	void invalidMessageAndItsDuplicateAreBothRejected() {
		deliver("ugyldig-dublet-foerste.json");
		deliver("ugyldig-dublet-gensendt.xml");

		assertThat(flow.savedMails()).isEmpty();
		assertThat(flow.negativeAcknowledgements())
				.as("begge skal besvares negativt, ellers står afsenderen uden svar på den anden")
				.hasSize(2);
		assertThat(flow.negativeAcknowledgements().values())
				.allMatch(reason -> reason.contains("category"));
	}

	@Test
	@DisplayName("3.2.4: ukendte felter i beskeden forhindrer ikke indlæsning")
	void unknownElementsAreIgnored() {
		deliver("besked-med-ukendte-felter.xml");

		assertThat(flow.savedMails()).hasSize(1);
		assertThat(flow.negativeAcknowledgements()).isEmpty();
	}

	@Test
	@DisplayName("3.2.3: tidsstempler med tidszone omregnes til dansk tid")
	void timestampsWithTimezoneAreConverted() {
		deliver("besked-med-tidszone.json");

		assertThat(flow.savedMails()).hasSize(1);
		assertThat(flow.savedMails().getFirst().getPayloads())
				.extracting(payload -> payload.getSentAt())
				.as("08:00+01:00 er 08:00 dansk tid — omregningen må ikke flytte tidspunktet")
				.contains(java.time.LocalDateTime.of(2024, 11, 2, 8, 0));
	}

	@Test
	@DisplayName("3.2.5.2: tråden samles på Communication.identifier")
	void threadKeyIsTheCommunicationIdentifier() {
		deliver("duplicate-first.json");

		assertThat(flow.savedMails().getFirst().getConversationId())
				.as("protokollen kalder den communication identifier og kræver at tråden samles på den")
				.isNotBlank();
	}

	@Test
	@DisplayName("3.2.2: beskeden arkiveres som den kom, så beviset for hvad vi modtog bevares")
	void theReceivedMessageIsArchived() {
		deliver("besked-med-bilag.json");

		assertThat(flow.archived()).hasSize(1);
	}

	private void deliver(String navn) {
		flow.deliver(navn, read(navn));
	}

	private static byte[] read(String navn) {
		try (InputStream in = CareCommunicationReceiveTest.class.getResourceAsStream(
				"/fixtures/carecommunication-receive/" + navn)) {
			return in.readAllBytes();
		}
		catch (IOException e) {
			throw new IllegalStateException("Kunne ikke læse " + navn, e);
		}
	}
}
