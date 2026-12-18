package dk.digitalidentity.medcommailbox.service.receivers;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.mapper.AcknowledgementErrorCode;
import dk.digitalidentity.medcommailbox.mapper.FhirCareCommunicationMapper;
import dk.digitalidentity.medcommailbox.model.entity.BinaryMessage;
import dk.digitalidentity.medcommailbox.model.entity.Inbox;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReceiptType;
import dk.digitalidentity.medcommailbox.service.BinaryMessageService;
import dk.digitalidentity.medcommailbox.service.FhirAcknowledgementService;
import dk.digitalidentity.medcommailbox.service.FhirProfileValidationService;
import dk.digitalidentity.medcommailbox.service.InboxSubscriberService;
import dk.digitalidentity.medcommailbox.service.MailService;
import dk.digitalidentity.medcommailbox.service.MedcomLogService;
import dk.digitalidentity.medcommailbox.service.RecipientService;
import dk.digitalidentity.medcommailbox.service.S3Service;
import org.hl7.fhir.r4.model.Bundle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Driver modtagelsen af en CareCommunication med rigtige mappere og fakes udenom, så en
 * testklasse kan levere MedComs egne eksempler og se hvad brugeren ville få at se.
 */
final class CareCommunicationReceiveFlow {

	/** De fem modtagere MedComs eksempler er adresseret til; alle skal være konfigureret for at blive taget imod. */
	static final List<String> RECEIVER_EANS = List.of(
			"5790001353308", "5790001387419", "5790000121526", "5790000209354", "5790002408496");

	private final MedcomMailboxConfiguration config = new MedcomMailboxConfiguration();
	private final FhirMailReceiver receiver;

	private final Map<String, MedcomLog> incomingLogs = new LinkedHashMap<>();
	private final List<Mail> savedMails = new ArrayList<>();
	private final List<Object> publishedEvents = new ArrayList<>();
	private final List<String> positiveAcknowledgements = new ArrayList<>();
	private final Map<String, String> negativeAcknowledgements = new LinkedHashMap<>();
	private final Set<String> failedKeys = new LinkedHashSet<>();
	private final Map<String, byte[]> archived = new LinkedHashMap<>();
	private final List<BinaryMessage> binaryMessages = new ArrayList<>();

	CareCommunicationReceiveFlow(FhirContext fhirContext, boolean validate) {
		config.setFhirEnabled(true);
		config.setFhirValidateIncoming(validate);
		config.getS3().setBucketName("test");
		config.getS3().setInDirectory("medcom/in");
		config.getS3().setOutDirectory("medcom/out");
		config.getS3().setBinDirectory("medcom/bin");
		config.setSenders(RECEIVER_EANS.stream().map(CareCommunicationReceiveFlow::sender).toList());

		receiver = new FhirMailReceiver(config,
				new FhirCareCommunicationMapper(fhirContext),
				fakeAcknowledgementService(),
				new FhirProfileValidationService(fhirContext),
				fakeMailService(),
				fakeLogService(),
				fakeRecipientService(),
				fakeS3Service(),
				fakeSubscriberService(),
				null,
				fakeBinaryMessageService(),
				publishedEvents::add);
	}

	/** Kører én besked gennem modtagelsen, som en hentning fra indbakken ville. */
	void deliver(String fileName, byte[] contents) {
		MedcomReceiver.MedcomXml xml = MedcomReceiver.MedcomXml.builder()
				.s3Key(config.getS3().getInDirectory() + "/" + fileName)
				.fileContents(contents)
				.parsedValue(parse(contents))
				.build();
		receiver.handle(xml);
	}

	private Object parse(byte[] contents) {
		FhirContext fhirContext = FhirContext.forR4();
		String text = new String(contents, java.nio.charset.StandardCharsets.UTF_8).trim();
		return text.startsWith("{")
				? fhirContext.newJsonParser().parseResource(text)
				: fhirContext.newXmlParser().parseResource(text);
	}

	// ── Hvad testen kan se ──────────────────────────────────────────────────

	List<Mail> savedMails() {
		return List.copyOf(savedMails);
	}

	List<Object> publishedEvents() {
		return List.copyOf(publishedEvents);
	}

	List<String> positiveAcknowledgements() {
		return List.copyOf(positiveAcknowledgements);
	}

	/** Afviste beskeder: nøgle er beskedens id, værdi er den fejltekst afsenderen får. */
	Map<String, String> negativeAcknowledgements() {
		return Map.copyOf(negativeAcknowledgements);
	}

	Set<String> failedKeys() {
		return Set.copyOf(failedKeys);
	}

	/** Bilagene som resten af systemet henter dem: uden en BinaryMessage kan brugeren ikke få fat i filen. */
	List<BinaryMessage> binaryMessages() {
		return List.copyOf(binaryMessages);
	}

	Map<String, byte[]> archived() {
		return Map.copyOf(archived);
	}

	// ── Fakes ───────────────────────────────────────────────────────────────

	private static Sender sender(String ean) {
		Sender sender = new Sender();
		sender.setEanIdentifier(ean);
		sender.setIdentifier(ean);
		sender.setOrganisationName("Testmodtager");
		return sender;
	}

	private FhirAcknowledgementService fakeAcknowledgementService() {
		FhirAcknowledgementService service = mock(FhirAcknowledgementService.class);
		doAnswer(invocation -> {
			Bundle bundle = invocation.getArgument(0);
			// Som den rigtige service: udfaldet sættes på logposten, og det er den værdi
			// dubletgrenen læser for at afgøre om den skal kvittere igen.
			MedcomLog log = invocation.getArgument(1);
			log.setReceiptType(ReceiptType.POSITIVE);
			positiveAcknowledgements.add(bundle.getId());
			return null;
		}).when(service).sendPositiveReceipt(any(), any(), any(Boolean.class));
		doAnswer(invocation -> {
			Bundle bundle = invocation.getArgument(1);
			AcknowledgementErrorCode code = invocation.getArgument(2);
			negativeAcknowledgements.put(bundle.getId(), code + ": " + invocation.getArgument(3));
			return null;
		}).when(service).sendNegativeReceipt(any(), any(), any(), anyString());
		doAnswer(invocation -> {
			failedKeys.add(invocation.getArgument(0));
			return null;
		}).when(service).failS3Key(anyString());
		return service;
	}

	private MailService fakeMailService() {
		MailService service = mock(MailService.class);
		when(service.save(any(Mail.class))).thenAnswer(invocation -> {
			Mail mail = invocation.getArgument(0);
			savedMails.add(mail);
			return mail;
		});
		doAnswer(invocation -> {
			archived.put(invocation.getArgument(1), invocation.getArgument(2));
			return null;
		}).when(service).toArchive(any(), anyString(), any());
		return service;
	}

	private MedcomLogService fakeLogService() {
		MedcomLogService service = mock(MedcomLogService.class);
		when(service.getIncomingByLetterIdentifier(anyString()))
				.thenAnswer(i -> Optional.ofNullable(incomingLogs.get(i.<String>getArgument(0))));
		when(service.save(any(MedcomLog.class))).thenAnswer(invocation -> {
			MedcomLog log = invocation.getArgument(0);
			incomingLogs.put(log.getLetterIdentifier(), log);
			return log;
		});
		return service;
	}

	private RecipientService fakeRecipientService() {
		RecipientService service = mock(RecipientService.class);
		when(service.findByEanIdentifier(anyString())).thenReturn(Optional.empty());
		when(service.save(any(Recipient.class))).thenAnswer(i -> i.getArgument(0));
		return service;
	}

	private S3Service fakeS3Service() {
		S3Service service = mock(S3Service.class);
		when(service.upload(anyString(), anyString(), any()))
				.thenAnswer(i -> i.getArgument(0) + "/" + i.getArgument(1));
		return service;
	}

	private BinaryMessageService fakeBinaryMessageService() {
		BinaryMessageService service = mock(BinaryMessageService.class);
		when(service.save(any(BinaryMessage.class))).thenAnswer(invocation -> {
			BinaryMessage message = invocation.getArgument(0);
			binaryMessages.add(message);
			return message;
		});
		return service;
	}

	private InboxSubscriberService fakeSubscriberService() {
		InboxSubscriberService service = mock(InboxSubscriberService.class);
		when(service.getOrCreateInbox(anyString())).thenReturn(new Inbox());
		return service;
	}
}
