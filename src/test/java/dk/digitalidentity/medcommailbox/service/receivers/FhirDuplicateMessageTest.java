package dk.digitalidentity.medcommailbox.service.receivers;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.mapper.FhirCareCommunicationMapper;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.service.FhirAcknowledgementService;
import dk.digitalidentity.medcommailbox.service.MailService;
import dk.digitalidentity.medcommailbox.service.MedcomLogService;
import org.hl7.fhir.r4.model.Bundle;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * En gensendelse bærer nyt Bundle.id men er den samme besked, og må ikke indlæses to gange.
 * MedComs dubletpar R-Tek-K/L er netop det par: forskellig Bundle.id, samme MessageHeader og Communication.
 */
class FhirDuplicateMessageTest {

	private static FhirCareCommunicationMapper mapper;

	private final Map<String, MedcomLog> incomingLogs = new LinkedHashMap<>();
	private FhirAcknowledgementService ackService;
	private FhirMailReceiver receiver;

	@BeforeAll
	static void createContext() {
		mapper = new FhirCareCommunicationMapper(FhirContext.forR4());
	}

	@BeforeEach
	void setUp() {
		MedcomMailboxConfiguration config = new MedcomMailboxConfiguration();
		config.setFhirEnabled(true);
		config.setFhirValidateIncoming(false);

		MedcomLogService logService = mock(MedcomLogService.class);
		when(logService.getIncomingByLetterIdentifier(anyString()))
				.thenAnswer(i -> Optional.ofNullable(incomingLogs.get((String) i.getArgument(0))));

		ackService = mock(FhirAcknowledgementService.class);
		receiver = new FhirMailReceiver(config, mapper, ackService, null,
				mock(MailService.class), logService, null, null, null, null, null, event -> { });
	}

	@Test
	void aResentMessageIsNotLoadedTwice() {
		weLoaded("duplicate-first.json");

		receiver.handle(message("duplicate-resent.xml"));

		verify(ackService).failS3Key("medcom/in/duplicate-resent.xml");
		verify(ackService, never()).sendNegativeReceipt(any(), any(), any(), any());
	}

	/** Uden denne ville et filter der afviste alt også bestå testen ovenfor. */
	@Test
	void aMessageNotSeenBeforeIsNotTreatedAsADuplicate() {
		receiver.handle(message("duplicate-resent.xml"));

		verify(ackService).sendNegativeReceipt(any(), any(), any(), any());
	}

	/** Registrerer beskeden som allerede indlæst, med den letter-identifikator modtageflowet selv udleder. */
	private void weLoaded(String fileName) {
		Bundle bundle = mapper.parseBundle(read(fileName));
		String letterIdentifier = mapper.fromCareCommunicationToMail(bundle).mail().getLetterIdentifier();
		MedcomLog loaded = new MedcomLog();
		loaded.setLetterIdentifier(letterIdentifier);
		loaded.setIncomming(true);
		incomingLogs.put(letterIdentifier, loaded);
	}

	private static MedcomReceiver.MedcomXml message(String fileName) {
		String contents = read(fileName);
		return MedcomReceiver.MedcomXml.builder()
				.fileContents(contents.getBytes(StandardCharsets.UTF_8))
				.s3Key("medcom/in/" + fileName)
				.parsedValue(mapper.parseBundle(contents))
				.build();
	}

	private static String read(String fileName) {
		String path = "fixtures/carecommunication-receive/" + fileName;
		try (InputStream in = FhirDuplicateMessageTest.class.getClassLoader().getResourceAsStream(path)) {
			if (in == null) {
				throw new IllegalStateException("Missing fixture " + path);
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}
}
