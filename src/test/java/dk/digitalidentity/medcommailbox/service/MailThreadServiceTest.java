package dk.digitalidentity.medcommailbox.service;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.dao.MailDao;
import dk.digitalidentity.medcommailbox.mapper.FhirCareCommunicationMapper;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MailPayload;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReferenceType;
import org.hl7.fhir.r4.model.Bundle;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * To beskeder med samme communication identifier er samme tråd. Hver af dem bærer historikken
 * med, så det samme afsnit findes i begge — og MedComs egne kopier er ikke tegnidentiske.
 */
class MailThreadServiceTest {

	private static final String EAN = "5790000121441";

	private static FhirCareCommunicationMapper mapper;

	@BeforeAll
	static void setUp() {
		mapper = new FhirCareCommunicationMapper(FhirContext.forR4());
	}

	@Test
	@DisplayName("3.2.5.4: afsnittene fra begge beskeder står i tråden, hvert af dem én gang")
	void segmentsFromBothMessagesAppearOnce() {
		Mail reply = received("traad-svar-uden-original.xml", LocalDateTime.of(2026, 9, 16, 20, 35));
		Mail newMessage = received("traad-ny-besked-efter-svar.json", LocalDateTime.of(2026, 9, 16, 20, 42));
		MailThreadService service = serviceFor(reply, newMessage);

		List<MailPayload> segments = service.segmentsFor(newMessage);

		assertThat(segments)
				.as("svaret bærer to afsnit og den nye besked ét, hvoraf det ene er det samme")
				.hasSize(2);
		assertThat(segments).extracting(MailPayload::getIdentifier).doesNotHaveDuplicates();
		assertThat(segments).extracting(MailPayload::getSentAt).isSorted();
	}

	@Test
	@DisplayName("Det delte afsnit vises som det stod i beskeden hvor det var beskedens eget")
	void theCopyFromTheMessageThatOwnedTheSegmentWins() {
		Mail reply = received("traad-svar-uden-original.xml", LocalDateTime.of(2026, 9, 16, 20, 35));
		Mail newMessage = received("traad-ny-besked-efter-svar.json", LocalDateTime.of(2026, 9, 16, 20, 42));
		MailThreadService service = serviceFor(reply, newMessage);

		MailPayload delt = service.segmentsFor(reply).stream()
				.filter(p -> p.getIdentifier().equals("urn:uuid:67ebe566-c20e-4885-8fff-5552875ef74c"))
				.findFirst().orElseThrow();

		assertThat(delt.getMail())
				.as("kopierne er ikke tegnidentiske, så valget skal være det samme hver gang")
				.isSameAs(newMessage);
	}

	@Test
	@DisplayName("Historikken er trådens afsnit uden det der allerede står som beskedens egen tekst")
	void historyLeavesOutTheMessagesOwnText() {
		Mail reply = received("traad-svar-uden-original.xml", LocalDateTime.of(2026, 9, 16, 20, 35));
		Mail newMessage = received("traad-ny-besked-efter-svar.json", LocalDateTime.of(2026, 9, 16, 20, 42));
		MailThreadService service = serviceFor(reply, newMessage);

		assertThat(service.historyFor(newMessage))
				.extracting(MailPayload::getIdentifier)
				.containsExactly("urn:uuid:ac353781-0e43-447d-80f4-d090028abcc1");
	}

	@Test
	@DisplayName("Et bilag fra en anden besked i tråden bliver stående i historikken")
	void anAttachmentFromAnotherMessageStaysInTheHistory() {
		Mail withAttachment = new Mail();
		withAttachment.setId(1);
		withAttachment.setConversationId("traad");
		withAttachment.setAssociatedIdentifier(EAN);
		withAttachment.getPayloads().add(attachment(withAttachment, "urn:uuid:bilag"));

		Mail later = new Mail();
		later.setId(2);
		later.setConversationId("traad");
		later.setAssociatedIdentifier(EAN);
		later.getPayloads().add(text(later, "urn:uuid:tekst"));

		assertThat(serviceFor(withAttachment, later).historyFor(later))
				.as("filen ligger kun i den anden beskeds filliste, så skjules den her, forsvinder den helt")
				.extracting(MailPayload::getIdentifier)
				.contains("urn:uuid:bilag");
	}

	@Test
	@DisplayName("Et svar bygger videre på trådens nyeste besked, ikke den man svarer fra")
	void replyBuildsOnTheNewestMessageInTheThread() {
		Mail reply = received("traad-svar-uden-original.xml", LocalDateTime.of(2026, 9, 16, 20, 35));
		Mail newMessage = received("traad-ny-besked-efter-svar.json", LocalDateTime.of(2026, 9, 16, 20, 42));
		MailThreadService service = serviceFor(reply, newMessage);

		assertThat(service.newestInThread(reply))
				.as("ellers taber svaret de afsnit der er kommet siden")
				.isSameAs(newMessage);
	}

	@Test
	@DisplayName("Et båret bilag bliver stående i historikken, beskedens eget står kun i fillisten")
	void aCarriedAttachmentStaysInTheHistory() {
		Mail forward = new Mail();
		forward.setId(1);
		forward.getPayloads().add(attachment(forward, "urn:uuid:egen"));
		MailPayload baaret = attachment(forward, "urn:uuid:baaret");
		baaret.setAttachmentTitle("Kalenderoversigt");
		forward.getPayloads().add(baaret);

		Reference egenFil = new Reference();
		egenFil.setFilename("Bilag.pdf");
		forward.setReferences(List.of(egenFil));

		assertThat(serviceFor(forward).historyFor(forward))
				.as("den bårne fil findes kun som afsnit, så skjules den, forsvinder den helt")
				.containsExactly(baaret);
	}

	@Test
	@DisplayName("Filen i listen finder sit afsnit, så forfatter og organisation kan vises ved den")
	void filesFindTheirSegment() {
		Mail mail = new Mail();
		mail.setId(1);
		MailPayload bilag = attachment(mail, "urn:uuid:bilag");
		bilag.setAttachmentIncluded(true);
		bilag.setAuthorName("Michael Burns");
		bilag.setAuthorOrganisation("Klinik for Ældresygdomme");
		mail.getPayloads().add(bilag);
		mail.getPayloads().add(text(mail, "urn:uuid:tekst"));

		MailPayload baaret = attachment(mail, "urn:uuid:baaret");
		baaret.setAttachmentIncluded(false);   // henvisning til en fil fra en tidligere besked
		mail.getPayloads().add(0, baaret);

		Reference fil = new Reference();
		fil.setId(7);
		fil.setFilename("Bilag");
		fil.setReferenceType(ReferenceType.BIN);
		mail.setReferences(List.of(fil));

		assertThat(serviceFor(mail).segmentsForFiles(mail))
				.containsExactly(org.assertj.core.api.Assertions.entry(7L, bilag));
	}

	@Test
	@DisplayName("Bilagsafsnittet peger på filen i den besked der bar den, ikke på en der bare hedder noget lignende")
	void attachmentSegmentsFindTheirFile() {
		Mail withAttachment = new Mail();
		withAttachment.setId(1);
		withAttachment.getPayloads().add(attachment(withAttachment, "urn:uuid:bilag"));
		MailPayload udenFil = attachment(withAttachment, "urn:uuid:mangler");
		udenFil.setAttachmentTitle("Findes ikke");
		withAttachment.getPayloads().add(udenFil);

		Reference fil = new Reference();
		fil.setId(7);
		fil.setFilename("Bilag.pdf");
		fil.setReferenceType(ReferenceType.BIN);
		Reference link = new Reference();
		link.setFilename("Bilag");   // et link kan hedde det samme, men kan ikke hentes
		link.setReferenceType(ReferenceType.URL);
		withAttachment.setReferences(List.of(link, fil));

		Map<MailPayload, Reference> files = serviceFor(withAttachment).filesFor(withAttachment.getPayloads());

		assertThat(files).containsOnlyKeys(withAttachment.getPayloads().get(0));
		assertThat(files.values()).containsExactly(fil);
	}

	@Test
	@DisplayName("En videresendelse finder filen til et bilag som en tidligere besked i tråden bar")
	void filesInThreadComeFromTheMessageThatCarriedThem() {
		Mail original = inThread(1);
		original.getPayloads().add(attachment(original, "urn:uuid:bilag"));
		Reference fil = new Reference();
		fil.setFilename("Bilag.pdf");
		fil.setReferenceType(ReferenceType.BIN);
		original.setReferences(List.of(fil));

		Mail svar = inThread(2);
		MailPayload henvisning = attachment(svar, "urn:uuid:bilag");
		henvisning.setAttachmentIncluded(false);
		svar.getPayloads().add(henvisning);

		assertThat(serviceFor(original, svar).filesInThread(svar))
				.containsExactly(org.assertj.core.api.Assertions.entry("urn:uuid:bilag", fil));
	}

	@Test
	@DisplayName("En sendt videresendelse finder filen i den videresendte tråd, ikke en ny fil med samme navn")
	void aForwardFindsItsFilesInTheThreadItForwarded() {
		Mail original = inThread(1);
		original.getPayloads().add(attachment(original, "urn:uuid:bilag"));
		Reference fil = new Reference();
		fil.setFilename("Bilag.pdf");
		fil.setReferenceType(ReferenceType.BIN);
		original.setReferences(List.of(fil));

		Mail svar = inThread(2);
		MailPayload henvisning = attachment(svar, "urn:uuid:bilag");
		henvisning.setAttachmentIncluded(false);
		svar.getPayloads().add(henvisning);

		Mail videresendelse = new Mail();
		videresendelse.setId(3);
		videresendelse.setForwardedFrom(svar);
		videresendelse.getPayloads().add(attachment(videresendelse, "urn:uuid:bilag"));
		videresendelse.getPayloads().add(attachment(videresendelse, "urn:uuid:nyt-bilag"));
		Reference nyFil = new Reference();
		nyFil.setFilename("Bilag.pdf");
		nyFil.setReferenceType(ReferenceType.BIN);
		videresendelse.setReferences(List.of(nyFil));

		assertThat(serviceFor(original, svar).filesInThread(videresendelse))
				.containsExactly(
						org.assertj.core.api.Assertions.entry("urn:uuid:bilag", fil),
						org.assertj.core.api.Assertions.entry("urn:uuid:nyt-bilag", nyFil));
	}

	@Test
	@DisplayName("3.2.4.3: tråden står med nyeste øverst, også når man åbner en ældre besked")
	void theOpenedMessageTakesItsPlaceInTimeOrder() {
		Mail aeldre = inThread(1);
		MailPayload aeldreTekst = text(aeldre, "urn:uuid:aeldre");
		aeldreTekst.setSentAt(LocalDateTime.of(2026, 9, 1, 9, 0));
		aeldre.getPayloads().add(aeldreTekst);
		Mail nyere = inThread(2);
		MailPayload nyereTekst = text(nyere, "urn:uuid:nyere");
		nyereTekst.setSentAt(LocalDateTime.of(2026, 9, 1, 10, 0));
		nyere.getPayloads().add(nyereTekst);
		MailThreadService service = serviceFor(aeldre, nyere);

		assertThat(service.conversationFor(aeldre, service.historyFor(aeldre))).containsExactly(nyereTekst, aeldreTekst);
	}

	private static Mail inThread(long id) {
		Mail mail = new Mail();
		mail.setId(id);
		mail.setConversationId("urn:uuid:traad");
		mail.setAssociatedIdentifier(EAN);
		return mail;
	}

	private static MailPayload attachment(Mail mail, String identifier) {
		MailPayload payload = new MailPayload();
		payload.setMail(mail);
		payload.setIdentifier(identifier);
		payload.setAttachmentTitle("Bilag");
		payload.setAttachmentIncluded(true);
		payload.setSentAt(LocalDateTime.of(2026, 9, 1, 8, 0));
		return payload;
	}

	private static MailPayload text(Mail mail, String identifier) {
		MailPayload payload = new MailPayload();
		payload.setMail(mail);
		payload.setIdentifier(identifier);
		payload.setContent("tekst");
		payload.setSentAt(LocalDateTime.of(2026, 9, 2, 8, 0));
		return payload;
	}

	private MailThreadService serviceFor(Mail... thread) {
		MailDao dao = mock(MailDao.class);
		when(dao.findByConversationIdAndAssociatedIdentifierAndDraftFalseAndFolderNot(anyString(), anyString(), any()))
				.thenReturn(List.of(thread));
		return new MailThreadService(dao);
	}

	private static Mail received(String fixture, LocalDateTime receivedAt) {
		Mail mail = mapper.fromCareCommunicationToMail(parse(fixture)).mail();
		mail.setReceived(receivedAt);
		mail.setAssociatedIdentifier(EAN);
		return mail;
	}

	private static Bundle parse(String fixture) {
		try {
			String text = new String(MailThreadServiceTest.class.getResourceAsStream(
					"/fixtures/carecommunication-receive/" + fixture).readAllBytes(), StandardCharsets.UTF_8);
			FhirContext context = FhirContext.forR4();
			return (Bundle) (text.trim().startsWith("{")
					? context.newJsonParser().parseResource(text)
					: context.newXmlParser().parseResource(text));
		}
		catch (Exception e) {
			throw new IllegalStateException("Kunne ikke læse " + fixture, e);
		}
	}
}
