package dk.digitalidentity.medcommailbox.service;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.mapper.AbstractFhirMapper;
import dk.digitalidentity.medcommailbox.mapper.AcknowledgementErrorCode;
import dk.digitalidentity.medcommailbox.mapper.FhirAcknowledgementMapper;
import dk.digitalidentity.medcommailbox.model.entity.FailedS3Key;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.enums.MessageFormat;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReceiptType;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.MessageHeader;
import org.hl7.fhir.r4.model.Organization;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * Shared service for sending FHIR Acknowledgements (positive and negative).
 * Used by both FhirMailReceiver and MailReceiver.
 */
@Slf4j
@Service
public class FhirAcknowledgementService {

	private static final String GLN_SYSTEM = "https://www.gs1.org/gln";
	private static final DateTimeFormatter FILE_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss");

	private final FhirAcknowledgementMapper fhirAcknowledgementMapper;
	private final FhirContext fhirContext;
	private final S3Service s3Service;
	private final MedcomMailboxConfiguration config;
	private final MedcomLogService logService;
	private final FailedS3KeyService failedS3KeyService;

	public FhirAcknowledgementService(FhirAcknowledgementMapper fhirAcknowledgementMapper,
			FhirContext fhirContext,
			S3Service s3Service,
			MedcomMailboxConfiguration config,
			MedcomLogService logService,
			FailedS3KeyService failedS3KeyService) {
		this.fhirAcknowledgementMapper = fhirAcknowledgementMapper;
		this.fhirContext = fhirContext;
		this.s3Service = s3Service;
		this.config = config;
		this.logService = logService;
		this.failedS3KeyService = failedS3KeyService;
	}

	/**
	 * Sends a positive FHIR Acknowledgement for the given original Bundle.
	 * Updates the provided MedcomLog with receipt details.
	 *
	 * @param originalBundle the incoming FHIR Bundle to acknowledge
	 * @param receiptLog     the MedcomLog to update with receipt info
	 * @param save           whether to persist the log immediately
	 */
	public void sendPositiveReceipt(Bundle originalBundle, MedcomLog receiptLog, boolean save) {
		LocalDateTime now = LocalDateTime.now();
		Sender ackSender = resolveAckSender(originalBundle);
		if (ackSender == null) {
			log.error("Cannot send FHIR positive acknowledgement - no matching sender config found");
			return;
		}

		Bundle ackBundle = fhirAcknowledgementMapper.buildPositiveAcknowledgement(originalBundle, ackSender);
		String ackXml = fhirContext.newXmlParser().setPrettyPrint(false).encodeResourceToString(ackBundle);
		byte[] file = ackXml.getBytes(StandardCharsets.UTF_8);
		String fileKey = generateFileKey("fhir_positive_ack", now);
		s3Service.upload(config.getS3().getOutDirectory(), fileKey, file);

		receiptLog.setReceiptTts(now);
		receiptLog.setReceiptType(ReceiptType.POSITIVE);
		receiptLog.setReceiptXml(ackXml);
		receiptLog.setReceiptS3FileKey(fileKey);
		receiptLog.setMessageFormat(MessageFormat.FHIR);

		if (save) {
			logService.save(receiptLog);
		}
	}

	/**
	 * Sends a negative FHIR Acknowledgement and creates a MedcomLog entry.
	 *
	 * @param originalContent raw bytes of the original message (for logging)
	 * @param originalBundle  the parsed FHIR Bundle
	 * @param errorCode       the coded reason for the rejection
	 * @param errorText       the exact error, as precise as we can make it
	 */
	public void sendNegativeReceipt(byte[] originalContent, Bundle originalBundle,
			AcknowledgementErrorCode errorCode, String errorText) {
		LocalDateTime now = LocalDateTime.now();
		Sender ackSender = resolveAckSender(originalBundle);
		if (ackSender == null) {
			log.error("Cannot send FHIR negative acknowledgement - no matching sender config found");
			return;
		}

		Bundle ackBundle = fhirAcknowledgementMapper.buildNegativeAcknowledgement(
				originalBundle, ackSender, errorCode, errorText);
		String ackXml = fhirContext.newXmlParser().setPrettyPrint(false).encodeResourceToString(ackBundle);
		byte[] file = ackXml.getBytes(StandardCharsets.UTF_8);
		String fileKey = generateFileKey("fhir_negative_ack", now);
		s3Service.upload(config.getS3().getOutDirectory(), fileKey, file);

		String envelopeIdentifier = AbstractFhirMapper.logicalId(originalBundle);
		String letterIdentifier = extractLetterIdentifier(originalBundle, envelopeIdentifier);

		MedcomLog medcomLog = new MedcomLog();
		logService.setMessage(medcomLog, new String(originalContent, StandardCharsets.UTF_8));
		medcomLog.setMailTts(now);
		medcomLog.setIncomming(true);
		medcomLog.setReceiptType(ReceiptType.NEGATIVE);
		medcomLog.setEnvelopeIdentifier(envelopeIdentifier);
		medcomLog.setLetterIdentifier(letterIdentifier);
		medcomLog.setNegativeReceiptReason(errorText);
		medcomLog.setReceiptXml(ackXml);
		medcomLog.setReceiptTts(now);
		medcomLog.setReceiptS3FileKey(fileKey);
		medcomLog.setMessageFormat(MessageFormat.FHIR);
		logService.save(medcomLog);
	}

	/**
	 * Marks an S3 key as failed so it is not reprocessed.
	 */
	public void failS3Key(String s3Key) {
		FailedS3Key failedS3Key = new FailedS3Key();
		failedS3Key.setS3FileKey(s3Key);
		failedS3KeyService.save(failedS3Key);
	}

	/**
	 * Resolves which Sender config corresponds to the receiver of the original FHIR Bundle.
	 * The receiver in the incoming message is us, so we match by EAN against configured senders.
	 */
	public Sender resolveAckSender(Bundle originalBundle) {
		try {
			Organization receiverOrg = fhirAcknowledgementMapper.findReceiverOrganization(originalBundle)
					.orElse(null);
			if (receiverOrg == null) {
				log.error("Cannot resolve ack sender: incoming FHIR bundle has no resolvable destination receiver");
				return null;
			}

			String receiverEan = receiverOrg.getIdentifier().stream()
					.filter(id -> GLN_SYSTEM.equals(id.getSystem()))
					.map(Identifier::getValue)
					.filter(value -> value != null && !value.isBlank())
					.findFirst()
					.orElse(null);
			if (receiverEan == null) {
				log.error("Cannot resolve ack sender: receiver organization {} carries no GLN identifier",
						receiverOrg.getId());
				return null;
			}

			Sender sender = config.getSenders().stream()
					.filter(s -> receiverEan.equals(s.getEanIdentifier()))
					.findFirst()
					.orElse(null);
			if (sender == null) {
				log.error("Cannot resolve ack sender: no configured sender has EAN {}", receiverEan);
			}
			return sender;
		} catch (Exception e) {
			log.error("Failed to resolve ack sender from FHIR bundle: {}", e.getMessage());
			return null;
		}
	}

	private String extractLetterIdentifier(Bundle bundle, String fallback) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(MessageHeader.class::isInstance)
				.map(AbstractFhirMapper::logicalId)
				.findFirst()
				.orElse(fallback);
	}

	private String generateFileKey(String type, LocalDateTime timestamp) {
		return UUID.randomUUID() + "_" + type + "_" + timestamp.format(FILE_DATE_FORMAT) + ".xml";
	}

}
