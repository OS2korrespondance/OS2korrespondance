package dk.digitalidentity.medcommailbox.service;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.mapper.FhirAcknowledgementMapper;
import dk.digitalidentity.medcommailbox.mapper.FhirCareCommunicationMapper;
import dk.digitalidentity.medcommailbox.model.entity.FailedS3Key;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.enums.MessageFormat;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReceiptType;
import dk.digitalidentity.medcommailbox.service.receivers.FhirMailReceiver;
import dk.digitalidentity.medcommailbox.service.receivers.MailReceiver;
import dk.digitalidentity.medcommailbox.service.receivers.MedcomReceiver;
import jakarta.xml.bind.Unmarshaller;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The receive path driven from the in directory, so the routing and cleanup around a receipt are covered too. Needs JDK 21. */
final class AcknowledgementReceiveFlow {

	private final MedcomMailboxConfiguration config = new MedcomMailboxConfiguration();
	private final MedcomReceiveService receiveService = new MedcomReceiveService();

	private final Map<String, byte[]> inDirectory = new LinkedHashMap<>();

	private final List<String> outDirectory = new ArrayList<>();

	private final Set<String> deletedKeys = new LinkedHashSet<>();
	private final Set<String> failedKeys = new LinkedHashSet<>();

	private final Map<String, MedcomLog> logStore = new LinkedHashMap<>();

	private final Map<String, List<ReceiptType>> receivedReceipts = new LinkedHashMap<>();

	private final Map<String, Mail> mailStore = new LinkedHashMap<>();

	private final List<Mail> savedMails = new ArrayList<>();
	private final List<Object> publishedEvents = new ArrayList<>();

	AcknowledgementReceiveFlow(FhirContext fhirContext) {
		config.getS3().setBucketName("test");
		config.getS3().setInDirectory("medcom/in");
		config.getS3().setOutDirectory("medcom/out");

		S3Service s3Service = fakeS3();
		MedcomLogService logService = fakeLogService();
		FailedS3KeyService failedS3KeyService = fakeFailedS3KeyService();
		MailService mailService = fakeMailService();

		ReceiptHandler receiptHandler = new ReceiptHandler();
		ReflectionTestUtils.setField(receiptHandler, "logService", logService);
		ReflectionTestUtils.setField(receiptHandler, "failedS3KeyService", failedS3KeyService);
		ReflectionTestUtils.setField(receiptHandler, "eventPublisher", (org.springframework.context.ApplicationEventPublisher) publishedEvents::add);
		ReflectionTestUtils.setField(receiptHandler, "fhirAcknowledgementMapper", new FhirAcknowledgementMapper(fhirContext));

		// The real one: whether it claims a FHIR receipt decides if the file is cleaned up or failed.
		MailReceiver mailReceiver = new MailReceiver();
		ReflectionTestUtils.setField(mailReceiver, "mailService", mailService);

		FhirMailReceiver fhirMailReceiver = new FhirMailReceiver(config, null, null, null,
				mailService, logService, null, s3Service, null, null, null, publishedEvents::add);

		MedcomSenderService senderService = new MedcomSenderService(null,
				new FhirCareCommunicationMapper(fhirContext), fhirContext, s3Service, logService, mailService, config,
				new FhirProfileValidationService(fhirContext), null, null);

		List<MedcomReceiver> receivers = List.of(mailReceiver, fhirMailReceiver);

		ReflectionTestUtils.setField(receiveService, "configuration", config);
		ReflectionTestUtils.setField(receiveService, "unmarshaller", mock(Unmarshaller.class));
		ReflectionTestUtils.setField(receiveService, "fhirContext", fhirContext);
		ReflectionTestUtils.setField(receiveService, "failedS3KeyService", failedS3KeyService);
		ReflectionTestUtils.setField(receiveService, "s3Service", s3Service);
		ReflectionTestUtils.setField(receiveService, "receiptService", receiptHandler);
		ReflectionTestUtils.setField(receiveService, "senderService", senderService);
		ReflectionTestUtils.setField(receiveService, "receivers", receivers);
	}

	// ── Driving the flow ────────────────────────────────────────────────────

	/** Leaves behind what a sent message would, so an acknowledgement naming it has something to link to. */
	void weSentMessage(String messageIdentifier, String sentXml) {
		MedcomLog sent = new MedcomLog();
		sent.setEnvelopeIdentifier(messageIdentifier);
		sent.setLetterIdentifier(messageIdentifier);
		sent.setMessageFormat(MessageFormat.FHIR);
		sent.setMailXml(sentXml);
		logStore.put(messageIdentifier, sent);

		Mail sentMail = new Mail();
		sentMail.setEnvelopeIdentifier(messageIdentifier);
		sentMail.setLetterIdentifier(messageIdentifier);
		mailStore.put(messageIdentifier, sentMail);
	}

	Optional<Mail> mailFor(String messageIdentifier) {
		return Optional.ofNullable(mailStore.get(messageIdentifier));
	}

	/** Puts one file in the in directory and runs a single receive pass. */
	void deliver(String fileName, byte[] contents) {
		String key = config.getS3().getInDirectory() + "/" + fileName;
		inDirectory.put(key, contents);
		receiveService.receive();
	}

	// ── What the test can observe ───────────────────────────────────────────

	Optional<MedcomLog> logFor(String messageIdentifier) {
		return Optional.ofNullable(logStore.get(messageIdentifier));
	}

	List<ReceiptType> receivedReceiptsFor(String messageIdentifier) {
		return List.copyOf(receivedReceipts.getOrDefault(messageIdentifier, List.of()));
	}

	List<String> dispatched() {
		return List.copyOf(outDirectory);
	}

	Set<String> failedKeys() {
		return Set.copyOf(failedKeys);
	}

	Set<String> deletedKeys() {
		return Set.copyOf(deletedKeys);
	}

	List<Object> publishedEvents() {
		return List.copyOf(publishedEvents);
	}

	List<Mail> savedMails() {
		return List.copyOf(savedMails);
	}

	// ── Fakes ───────────────────────────────────────────────────────────────

	private S3Service fakeS3() {
		S3Service s3Service = mock(S3Service.class);
		try {
			when(s3Service.getFileKeysFromFolder(anyString())).thenAnswer(i -> {
				String folder = i.getArgument(0);
				return inDirectory.keySet().stream()
						.filter(k -> k.startsWith(folder) && !deletedKeys.contains(k))
						.toList();
			});
			when(s3Service.downloadBytes(anyString())).thenAnswer(i -> inDirectory.get((String) i.getArgument(0)));
			when(s3Service.upload(anyString(), anyString(), any())).thenAnswer(i -> {
				outDirectory.add(new String(i.getArgument(2), java.nio.charset.StandardCharsets.UTF_8));
				return i.getArgument(1);
			});
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
		org.mockito.Mockito.doAnswer(i -> {
			deletedKeys.add(i.getArgument(0));
			return null;
		}).when(s3Service).delete(anyString());
		return s3Service;
	}

	private MedcomLogService fakeLogService() {
		MedcomLogService logService = mock(MedcomLogService.class);

		// setMessage/messageOf gemmer beskeden i S3 når den er stor; her er den altid lille.
		doAnswer(invocation -> {
			invocation.getArgument(0, MedcomLog.class).setMailXml(invocation.getArgument(1, String.class));
			return null;
		}).when(logService).setMessage(any(), any());
		when(logService.messageOf(any())).thenAnswer(
				invocation -> invocation.getArgument(0, MedcomLog.class).getMailXml());
		when(logService.getFirstByEnvelopeIdentifier(anyString()))
				.thenAnswer(i -> Optional.ofNullable(logStore.get((String) i.getArgument(0))));
		when(logService.getFirstByLetterIdentifier(anyString()))
				.thenAnswer(i -> logStore.values().stream()
						.filter(l -> i.getArgument(0).equals(l.getLetterIdentifier()))
						.findFirst());
		when(logService.getByEnvelopeIdentifierAndLetterIdentifier(anyString(), anyString()))
				.thenAnswer(i -> Optional.ofNullable(logStore.get((String) i.getArgument(0))));
		when(logService.save(any())).thenAnswer(i -> {
			MedcomLog saved = i.getArgument(0);
			logStore.put(saved.getEnvelopeIdentifier(), saved);
			return saved;
		});
		doAnswer(i -> {
			receivedReceipts.computeIfAbsent(i.getArgument(0, MedcomLog.class).getEnvelopeIdentifier(), k -> new ArrayList<>())
					.add(i.getArgument(1, ReceiptType.class));
			return null;
		}).when(logService).addReceivedReceipt(any(), any(), any(), any(), any());
		return logService;
	}

	private FailedS3KeyService fakeFailedS3KeyService() {
		FailedS3KeyService service = mock(FailedS3KeyService.class);
		when(service.getByS3FileKey(anyString()))
				.thenAnswer(i -> failedKeys.contains(i.getArgument(0)) ? new FailedS3Key() : null);
		when(service.save(any())).thenAnswer(i -> {
			FailedS3Key failed = i.getArgument(0);
			failedKeys.add(failed.getS3FileKey());
			return failed;
		});
		return service;
	}

	private MailService fakeMailService() {
		MailService mailService = mock(MailService.class);
		when(mailService.findIncomingByEnvelopeIdentifierAndLetterIdentifier(anyString(), anyString(), anyBoolean()))
				.thenAnswer(i -> mailStore.get((String) i.getArgument(0)));
		when(mailService.save(any())).thenAnswer(i -> {
			Mail mail = i.getArgument(0);
			savedMails.add(mail);
			return mail;
		});
		return mailService;
	}
}
