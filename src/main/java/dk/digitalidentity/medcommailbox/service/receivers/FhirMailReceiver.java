package dk.digitalidentity.medcommailbox.service.receivers;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.event.NotificationEvent;
import dk.digitalidentity.medcommailbox.mapper.AcknowledgementErrorCode;
import dk.digitalidentity.medcommailbox.mapper.FhirAcknowledgementMapper;
import dk.digitalidentity.medcommailbox.mapper.FhirCareCommunicationMapper;
import dk.digitalidentity.medcommailbox.model.entity.Binary;
import dk.digitalidentity.medcommailbox.model.entity.BinaryMessage;
import dk.digitalidentity.medcommailbox.model.entity.Inbox;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.MessageFormat;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReceiptType;
import dk.digitalidentity.medcommailbox.model.entity.enums.Status;
import dk.digitalidentity.medcommailbox.service.BinaryMessageService;
import dk.digitalidentity.medcommailbox.service.FhirAcknowledgementService;
import dk.digitalidentity.medcommailbox.service.FhirProfileValidationService;
import dk.digitalidentity.medcommailbox.service.InboxSubscriberService;
import dk.digitalidentity.medcommailbox.service.MailService;
import dk.digitalidentity.medcommailbox.service.MedcomLogService;
import dk.digitalidentity.medcommailbox.service.MedcomSenderService;
import dk.digitalidentity.medcommailbox.service.ReceiptHandler;
import dk.digitalidentity.medcommailbox.service.RecipientService;
import dk.digitalidentity.medcommailbox.service.S3Service;
import dk.digitalidentity.medcommailbox.service.receivers.exceptions.HasAcknowledgementErrorCode;
import dk.digitalidentity.medcommailbox.service.receivers.exceptions.InvalidFhirMessageException;
import dk.digitalidentity.medcommailbox.service.receivers.exceptions.UnknownReceiverException;
import dk.digitalidentity.simple_queue.QueueMessage;
import dk.digitalidentity.simple_queue.json.JsonSimpleMessage;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Bundle;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static dk.digitalidentity.medcommailbox.event.Events.NOTIFICATION_QUEUE;

@Slf4j
@Component
public class FhirMailReceiver implements MedcomReceiver {

	private final MedcomMailboxConfiguration config;
	private final FhirCareCommunicationMapper fhirMapper;
	private final FhirAcknowledgementService fhirAckService;
	private final FhirProfileValidationService profileValidationService;
	private final MailService mailService;
	private final MedcomLogService logService;
	private final RecipientService recipientService;
	private final S3Service s3Service;
	private final InboxSubscriberService subscriberService;
	private final MedcomSenderService medcomSenderService;
	private final BinaryMessageService binaryMessageService;
	private final ApplicationEventPublisher eventPublisher;

	public FhirMailReceiver(MedcomMailboxConfiguration config,
			FhirCareCommunicationMapper fhirMapper,
			FhirAcknowledgementService fhirAckService,
			FhirProfileValidationService profileValidationService,
			MailService mailService,
			MedcomLogService logService,
			RecipientService recipientService,
			S3Service s3Service,
			InboxSubscriberService subscriberService,
			MedcomSenderService medcomSenderService,
			BinaryMessageService binaryMessageService,
			ApplicationEventPublisher eventPublisher) {
		this.config = config;
		this.fhirMapper = fhirMapper;
		this.fhirAckService = fhirAckService;
		this.profileValidationService = profileValidationService;
		this.mailService = mailService;
		this.logService = logService;
		this.recipientService = recipientService;
		this.s3Service = s3Service;
		this.subscriberService = subscriberService;
		this.medcomSenderService = medcomSenderService;
		this.binaryMessageService = binaryMessageService;
		this.eventPublisher = eventPublisher;
	}

	@Override
	public boolean isHandled(String filekey) {
		List<String> existingMailKeys = mailService
				.findByOriginalFolderAndDraftFalseAndS3FileKeyNotNull(Folder.INBOX)
				.stream()
				.map(Mail::getS3FileKey)
				.toList();
		return existingMailKeys.contains(filekey);
	}

	@Override
	public boolean supports(MedcomXml medcomXml) {
		if (!config.isFhirEnabled()) {
			return false;
		}
		return medcomXml.getParsedValue() instanceof Bundle bundle
				&& !FhirAcknowledgementMapper.isAcknowledgement(bundle);
	}

	@Transactional
	@Override
	public void handle(MedcomXml medcomXml) {
		if (!(medcomXml.getParsedValue() instanceof Bundle bundle)) {
			throw new IllegalArgumentException("Parsed value must be a FHIR Bundle");
		}

		// A message that does not conform to its profile is answered with a negative
		// acknowledgement rather than loaded — required by the Acknowledgement send protocol.
		// Validate before mapping: the mapper assumes the elements the profile guarantees.
		if (config.isFhirValidateIncoming()) {
			List<String> validationErrors = profileValidationService.findErrors(bundle);
			if (!validationErrors.isEmpty()) {
				log.warn("FHIR message {} failed profile validation with {} error(s)",
						medcomXml.getS3Key(), validationErrors.size());
				negativeReceipt(medcomXml, new InvalidFhirMessageException(validationErrors));
				return;
			}
		}

		FhirCareCommunicationMapper.IncomingCareCommunication incoming = fhirMapper.fromCareCommunicationToMail(bundle);
		Mail mail = incoming.mail();
		Map<String, byte[]> attachmentData = incoming.attachmentData();

		// Konvolutten indgår ikke: en gensendelse bærer nyt Bundle.id, men er den samme besked (MR7.R).
		MedcomLog existingLog = logService.getIncomingByLetterIdentifier(mail.getLetterIdentifier()).orElse(null);
		if (existingLog != null) {
			log.warn("FHIR message with letter {} has been loaded before. S3 key: {}",
					mail.getLetterIdentifier(), medcomXml.getS3Key());
			if (existingLog.getReceiptType() == ReceiptType.POSITIVE) {
				fhirAckService.sendPositiveReceipt(bundle, existingLog, true);
			}
			fhirAckService.failS3Key(medcomXml.getS3Key());
			return;
		}

		// Validate that the receiver EAN matches a configured sender
		String receiverEan = mail.getRecipient() != null ? mail.getRecipient().getEanIdentifier() : null;
		mail.setRecipient(null);
		if (receiverEan == null || config.getSenders().stream().noneMatch(s -> s.getEanIdentifier().equals(receiverEan))) {
			log.error("FHIR message {} has unknown receiver EAN: {}", medcomXml.getS3Key(), receiverEan);
			negativeReceipt(medcomXml, new UnknownReceiverException());
			return;
		}

		// Find or create the sender as a Recipient entity
		Recipient senderRecipient = recipientService.findByEanIdentifier(mail.getSender().getEanIdentifier())
				.orElseGet(() -> recipientService.save(mail.getSender()));
		mail.setSender(senderRecipient);

		// Bilag ligger inde i bundlen, men resten af systemet henter dem gennem en BinaryMessage
		// som OIOXML-stien opretter — uden den kan brugeren hverken se eller hente filerne.
		if (attachmentData != null && !attachmentData.isEmpty()) {
			BinaryMessage binaryMessage = new BinaryMessage();
			binaryMessage.setIncomming(true);
			binaryMessage.setEnvelopeIdentifier(mail.getEnvelopeIdentifier());
			binaryMessage.setLetterIdentifier(mail.getLetterIdentifier());
			for (Reference ref : mail.getReferences()) {
				byte[] data = attachmentData.get(ref.getObjectIdentifier());
				if (data != null) {
					String extension = ref.getObjectExtensionCode() != null ? ref.getObjectExtensionCode() : "bin";
					String key = s3Service.upload(config.getS3().getBinDirectory(),
							ref.getObjectIdentifier() + "." + extension, data);
					Binary binary = new Binary();
					binary.setIdentifier(ref.getObjectIdentifier());
					binary.setS3FileKey(key);
					binary.setExtensionCode(extension);
					binary.setOriginalSize((long) data.length);
					binary.setMessage(binaryMessage);
					binaryMessage.getBinaries().add(binary);
				}
			}
			if (!binaryMessage.getBinaries().isEmpty()) {
				mail.setBinaryMessage(binaryMessageService.save(binaryMessage));
			}
		}

		// Set fields not handled by the mapper
		mail.setS3FileKey(medcomXml.getS3Key());
		mail.setOriginalFolder(Folder.INBOX);
		mail.setStatus(Status.DONE);
		mail.setAssociatedIdentifier(receiverEan);

		Mail savedMail = mailService.save(mail);

		// Archive the raw FHIR XML
		String[] fileNameSplit = medcomXml.getS3Key().split("/");
		String fileName = fileNameSplit[fileNameSplit.length - 1]
				.replace(".xml", "")
				.replace(".json", "")
				.replace(".encrypted", "");
		mailService.toArchive(savedMail, fileName, medcomXml.getFileContents());

		// Auto-reply
		Inbox inbox = subscriberService.getOrCreateInbox(receiverEan);
		if (isAutoReplyActive(inbox)) {
			sendAutoReply(savedMail, inbox, receiverEan);
		}

		// Notification
		eventPublisher.publishEvent(QueueMessage.builder()
				.queue(NOTIFICATION_QUEUE)
				.body(JsonSimpleMessage.toJson(NotificationEvent.builder()
						.inboxEan(receiverEan)
						.negative(false)
						.build()))
				.build());

		// Logging and positive receipt
		MedcomLog medcomLog = new MedcomLog();
		medcomLog.setMailTts(LocalDateTime.now());
		logService.setMessage(medcomLog, new String(medcomXml.getFileContents(), StandardCharsets.UTF_8));
		medcomLog.setEnvelopeIdentifier(mail.getEnvelopeIdentifier());
		medcomLog.setLetterIdentifier(mail.getLetterIdentifier());
		medcomLog.setIncomming(true);
		medcomLog.setMessageFormat(MessageFormat.FHIR);

		fhirAckService.sendPositiveReceipt(bundle, medcomLog, false);
		logService.save(medcomLog);
	}

	@Override
	public boolean handleReceipt(ReceiptHandler.ReceiptResult receiptResult) {
		// Incoming FHIR acknowledgements for messages we sent
		// Not yet needed since outgoing FHIR is handled by the VANS provider
		return false;
	}

	@Override
	public void negativeReceipt(MedcomXml xml, Exception ex) {
		if (!(xml.getParsedValue() instanceof Bundle bundle)) {
			log.error("Cannot send FHIR negative receipt for non-Bundle: {}", xml.getS3Key());
			return;
		}
		String errorText = ex.getLocalizedMessage() != null ? ex.getLocalizedMessage() : "Ukendt fejl";
		AcknowledgementErrorCode errorCode = ex instanceof HasAcknowledgementErrorCode coded
				? coded.getAcknowledgementErrorCode()
				: AcknowledgementErrorCode.DATATYPE_WRONG;
		fhirAckService.sendNegativeReceipt(xml.getFileContents(), bundle, errorCode, errorText);
		fhirAckService.failS3Key(xml.getS3Key());
	}

	// ── Auto-reply ──────────────────────────────────────────────────────────

	private boolean isAutoReplyActive(Inbox inbox) {
		if (!inbox.isAutoReplyEnabled()) {
			return false;
		}
		// An auto-reply with nothing to say cannot be sent: the payload would carry no content, and
		// Communication.payload.content is required, so the message would go out invalid and be
		// rejected by whoever received it. Enabling the feature without writing the text is the same
		// as not having it on, and saying so beats sending something broken.
		if (inbox.getAutoReplyMessage() == null || inbox.getAutoReplyMessage().isBlank()) {
			log.warn("Auto-reply is enabled for inbox {} but has no message text, so nothing is sent",
					inbox.getId());
			return false;
		}
		LocalDate today = LocalDate.now();
		if (inbox.getAutoReplyStartDate() != null && today.isBefore(inbox.getAutoReplyStartDate())) {
			return false;
		}
		return inbox.getAutoReplyEndDate() == null || !today.isAfter(inbox.getAutoReplyEndDate());
	}

	/** Udskilt så autosvaret kan valideres uden at hele modtageflowet køres. */
	public static Mail autoReplyMail(Mail originalMail, Inbox inbox, Sender configSender) {
		Mail reply = new Mail();
		reply.setDraft(false);
		reply.setFolder(Folder.SENT);
		reply.setStatus(Status.DONE);
		reply.setPatient(originalMail.getPatient());
		reply.setSent(LocalDateTime.now());
		// The subject becomes the CareCommunication's topic, and the topic belongs to the thread.
		// An automatic reply must not rename the conversation it is answering — the counterparty
		// would see their thread retitled by a message they never asked for. The inbox's configured
		// auto-reply subject has no place in a FHIR message, where there is no per-message subject.
		reply.setSubject(originalMail.getSubject());
		reply.setContent(inbox.getAutoReplyMessage());
		reply.setAssociatedIdentifier(configSender.getEanIdentifier());
		reply.setAnswerTo(originalMail);
		reply.setRead(true);
		reply.setOriginalFolder(Folder.SENT);
		reply.setRecipient(originalMail.getSender());
		// Ingen medarbejder står bag et autosvar, men profilen kræver en forfatter med rolle på hvert
		// afsnit; postkassen selv er det sandeste svar.
		reply.setAuthorName(configSender.getOrganisationName());
		reply.setAuthorRoleText("Autosvar");
		return reply;
	}

	private void sendAutoReply(Mail originalMail, Inbox inbox, String receiverEan) {
		try {
			Sender configSender = config.getSenders().stream()
					.filter(s -> s.getEanIdentifier().equals(receiverEan))
					.findFirst()
					.orElse(null);
			if (configSender == null) {
				log.error("Cannot find sender config for auto-reply, EAN: {}", receiverEan);
				return;
			}
			Mail savedReply = mailService.save(autoReplyMail(originalMail, inbox, configSender));
			medcomSenderService.sendMessage(savedReply, configSender);
		} catch (Exception e) {
			log.error("Failed to send auto-reply for FHIR mail {}: {}", originalMail.getId(), e.getMessage(), e);
		}
	}

}
