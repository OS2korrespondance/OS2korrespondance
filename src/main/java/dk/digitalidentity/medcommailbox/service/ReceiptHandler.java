package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.event.NotificationEvent;
import dk.digitalidentity.medcommailbox.mapper.FhirAcknowledgementMapper;
import dk.digitalidentity.medcommailbox.model.entity.FailedS3Key;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.enums.MessageFormat;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReceiptType;
import dk.digitalidentity.medcommailbox.mapper.MedcomMapper;
import dk.digitalidentity.medcommailbox.service.receivers.MedcomReceiver;
import dk.digitalidentity.simple_queue.QueueMessage;
import dk.digitalidentity.simple_queue.json.JsonSimpleMessage;
import dk.oio.rep.sundcom_dk.medcom_dk.xml.schemas._2005._08._07.Emessage;
import dk.oio.rep.sundcom_dk.medcom_dk.xml.schemas._2005._08._07.NegativeReceipt;
import dk.oio.rep.sundcom_dk.medcom_dk.xml.schemas._2005._08._07.NegativeVansReceipt;
import dk.oio.rep.sundcom_dk.medcom_dk.xml.schemas._2005._08._07.PositiveReceipt;
import jakarta.transaction.Transactional;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Bundle;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static dk.digitalidentity.medcommailbox.event.Events.NOTIFICATION_QUEUE;
import static dk.digitalidentity.medcommailbox.util.EmessageUtil.getNegativeReceipt;
import static dk.digitalidentity.medcommailbox.util.EmessageUtil.getNegativeVansReceipt;
import static dk.digitalidentity.medcommailbox.util.EmessageUtil.getPositiveReceipt;

@Slf4j
@Service
public class ReceiptHandler {
    @Autowired
    private MedcomLogService logService;
    @Autowired
    private FailedS3KeyService failedS3KeyService;
	@Autowired
	private ApplicationEventPublisher eventPublisher;
	@Autowired
	private FhirAcknowledgementMapper fhirAcknowledgementMapper;

	@Getter
    @Setter
    public static class ReceiptResult {
        private String refuseText;
        private String envelopeIdentifier;
        private String letterIdentifier;
        private ReceiptType receiptType;
		private MessageFormat messageFormat;
		/** Sat når en AR skal udløse en gensendelse; handlingen sker i MedcomReceiveService. */
		private boolean resendRequested;
    }

	@Transactional
	public Optional<ReceiptResult> handleReceipt(final MedcomReceiver.MedcomXml medcomXml) {
		if (medcomXml.getParsedValue() instanceof Bundle bundle) {
			return handleFhirReceipt(medcomXml, bundle);
		}
		return handleOioXmlReceipt(medcomXml);
	}

	// ── OIOXML receipt handling ─────────────────────────────────────────────

	private Optional<ReceiptResult> handleOioXmlReceipt(final MedcomReceiver.MedcomXml medcomXml) {
		final Emessage receipt = (Emessage) medcomXml.getParsedValue();
		final ReceiptResult result = new ReceiptResult();
		result.setMessageFormat(MessageFormat.OIOXML);
		final AtomicReference<String> notifyEan = new AtomicReference<>();

		getPositiveReceipt(receipt).ifPresent(positiveReceipt -> {
			final PositiveReceipt.OriginalEmessage originalEmessage = positiveReceipt.getOriginalEmessage();
			result.setReceiptType(ReceiptType.POSITIVE);
			result.setEnvelopeIdentifier(originalEmessage.getOriginalEnvelopeIdentifier());
			result.setLetterIdentifier(originalEmessage.getOriginalLetters().stream()
					.findFirst()
					.map(PositiveReceipt.OriginalEmessage.OriginalLetter::getOriginalLetterIdentifier)
					.orElse(null));
		});
		getNegativeReceipt(receipt).ifPresent(negativeReceipt -> {
			final NegativeReceipt.OriginalEmessage originalEmessage = negativeReceipt.getOriginalEmessage();
			final String originalEnvelopeIdentifier = originalEmessage.getOriginalEnvelopeIdentifier();
			final String letterIdentifier = resolveLetterIdentifier(
					originalEnvelopeIdentifier,
					originalEmessage.getOriginalLetters().stream()
							.findFirst()
							.map(NegativeReceipt.OriginalEmessage.OriginalLetter::getOriginalLetterIdentifier)
							.orElse(null));
			result.setReceiptType(ReceiptType.NEGATIVE);
			result.setEnvelopeIdentifier(originalEnvelopeIdentifier);
			result.setLetterIdentifier(letterIdentifier);
			result.setRefuseText(MedcomMapper.medcomFreeTextContentToHtml(
					originalEmessage.getRefuseText() == null
							&& !originalEmessage.getOriginalLetters().isEmpty()
							? originalEmessage.getOriginalLetters().getFirst().getRefuseText()
							: originalEmessage.getRefuseText()));
			notifyEan.set(negativeReceipt.getReceiver().getEANIdentifier());
		});
		getNegativeVansReceipt(receipt).ifPresent(negativeVansReceipt -> {
			final NegativeVansReceipt.OriginalEmessage originalEmessage = negativeVansReceipt.getOriginalEmessage();
			final String originalEnvelopeIdentifier = originalEmessage.getOriginalEnvelopeIdentifier();
			final String letterIdentifier = resolveLetterIdentifier(
					originalEnvelopeIdentifier,
					originalEmessage.getOriginalLetters().stream()
							.findFirst()
							.map(NegativeVansReceipt.OriginalEmessage.OriginalLetter::getOriginalLetterIdentifier)
							.orElse(null));
			result.setReceiptType(ReceiptType.NEGATIVE_VANS);
			result.setEnvelopeIdentifier(originalEnvelopeIdentifier);
			result.setLetterIdentifier(letterIdentifier);
			result.setRefuseText(MedcomMapper.medcomFreeTextContentToHtml(
					originalEmessage.getRefuseText() == null
							&& !originalEmessage.getOriginalLetters().isEmpty()
							? originalEmessage.getOriginalLetters().getFirst().getRefuseText()
							: originalEmessage.getRefuseText()));
			notifyEan.set(negativeVansReceipt.getReceiver().getEANIdentifier());
		});
		if (result.getReceiptType() == null) {
			throw new RuntimeException("Tried to handle receipt with S3 file Key: " + medcomXml.getS3Key() + ", but positive, negative and negative vans receipt was null.");
		}
		if (result.getLetterIdentifier() == null) {
			FailedS3Key failedS3Key = new FailedS3Key();
			failedS3Key.setS3FileKey(medcomXml.getS3Key());
			failedS3KeyService.save(failedS3Key);
			log.warn("Could not resolve letter identifier for receipt with s3Key {} and envelopeIdentifier {}. No matching MedcomLog and receipt did not contain an OriginalLetter. Marking as failed and skipping.",
					medcomXml.getS3Key(), result.getEnvelopeIdentifier());
			return Optional.empty();
		}

		return notifyIfStored(persistReceiptResult(medcomXml, result), notifyEan.get());
	}

	// ── FHIR Acknowledgement handling ───────────────────────────────────────

	private Optional<ReceiptResult> handleFhirReceipt(final MedcomReceiver.MedcomXml medcomXml, final Bundle bundle) {
		FhirAcknowledgementMapper.IncomingAcknowledgement ack = fhirAcknowledgementMapper.parseAcknowledgement(bundle);

		ReceiptResult result = new ReceiptResult();
		result.setMessageFormat(MessageFormat.FHIR);
		String notifyEan = null;

		switch (ack.responseCode()) {
			case OK -> result.setReceiptType(ReceiptType.POSITIVE);
			case FATALERROR -> {
				result.setReceiptType(ReceiptType.NEGATIVE);
				result.setRefuseText(ack.errorText());
				notifyEan = ack.receiverEan();
			}
			case TRANSIENTERROR -> {
				result.setReceiptType(ReceiptType.TRANSIENT);
				result.setRefuseText(ack.errorText());
				notifyEan = ack.receiverEan();
			}
		}

		// For FHIR, the original MessageHeader.id serves as both envelope and letter identifier
		// since FHIR bundles use a single id scheme
		String originalMessageHeaderId = ack.originalMessageHeaderId();
		Optional<MedcomLog> existingLog = logService.getFirstByEnvelopeIdentifier(originalMessageHeaderId);
		if (existingLog.isEmpty()) {
			// Try letterIdentifier as fallback
			existingLog = logService.getFirstByLetterIdentifier(originalMessageHeaderId);
		}

		result.setEnvelopeIdentifier(existingLog.map(MedcomLog::getEnvelopeIdentifier).orElse(originalMessageHeaderId));
		result.setLetterIdentifier(existingLog.map(MedcomLog::getLetterIdentifier).orElse(originalMessageHeaderId));

		return notifyIfStored(persistReceiptResult(medcomXml, result), notifyEan);
	}

	// ── Shared persistence logic ────────────────────────────────────────────

	private Optional<ReceiptResult> persistReceiptResult(MedcomReceiver.MedcomXml medcomXml, ReceiptResult result) {
		final MedcomLog existingLog = logService.getByEnvelopeIdentifierAndLetterIdentifier(result.getEnvelopeIdentifier(), result.getLetterIdentifier())
				.orElseGet(MedcomLog::new);

		if (ReceiptType.NEGATIVE.equals(existingLog.getReceiptType())) {
			FailedS3Key failedS3Key = new FailedS3Key();
			failedS3Key.setS3FileKey(medcomXml.getS3Key());
			failedS3KeyService.save(failedS3Key);
			// Beskeden er afvist og ændres ikke, men kvitteringen skal stadig kunne ses (Acknowledgement Receive 3.4.2).
			logService.addReceivedReceipt(existingLog, result.getReceiptType(), result.getRefuseText(), medcomXml.getS3Key(), receiptText(medcomXml, result));
			log.warn("Handling receipt with s3Key {}. The mail that it is referring to has already received a negative receipt. Therefore this receipt will not change it.", medcomXml.getS3Key());
			return Optional.empty();
		}

		result.setResendRequested(shouldResend(existingLog, result, medcomXml.getS3Key()));

		existingLog.setReceiptTts(LocalDateTime.now());
		existingLog.setReceiptType(result.getReceiptType());
		existingLog.setEnvelopeIdentifier(result.getEnvelopeIdentifier());
		existingLog.setLetterIdentifier(result.getLetterIdentifier());
		existingLog.setReceiptS3FileKey(medcomXml.getS3Key());
		existingLog.setReceiptXml(receiptText(medcomXml, result));
		existingLog.setNegativeReceiptReason(result.getRefuseText());
		existingLog.setMessageFormat(result.getMessageFormat());
		logService.save(existingLog);
		logService.addReceivedReceipt(existingLog, result.getReceiptType(), result.getRefuseText(), medcomXml.getS3Key(), existingLog.getReceiptXml());

		return Optional.of(result);
	}

	/** En AA betyder at beskeden kom frem, og samme fil igen er ikke en ny AR. */
	private static boolean shouldResend(final MedcomLog existingLog, final ReceiptResult result, final String s3Key) {
		return result.getMessageFormat() == MessageFormat.FHIR
				&& result.getReceiptType() == ReceiptType.TRANSIENT
				&& existingLog.getReceiptType() != ReceiptType.POSITIVE
				&& existingLog.getResendCount() < MedcomSenderService.MAX_RESENDS
				&& !s3Key.equals(existingLog.getReceiptS3FileKey());
	}

	private static String receiptText(final MedcomReceiver.MedcomXml medcomXml, final ReceiptResult result) {
		return new String(medcomXml.getFileContents(), charsetOf(result.getMessageFormat()));
	}

	/** FHIR er UTF-8 pr. specifikation, OIOXML ISO-8859-1 som resten af den sti. */
	private static Charset charsetOf(final MessageFormat messageFormat) {
		return messageFormat == MessageFormat.FHIR ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1;
	}

	/** A discarded receipt must not notify anyone; the protocol asks the SUT to react on the first one only. */
	private Optional<ReceiptResult> notifyIfStored(final Optional<ReceiptResult> stored, final String ean) {
		if (stored.isPresent() && ean != null) {
			sendEmailNotification(ean);
		}
		return stored;
	}

	private void sendEmailNotification(final String ean) {
		eventPublisher.publishEvent(QueueMessage.builder()
				.queue(NOTIFICATION_QUEUE)
				.body(JsonSimpleMessage.toJson(NotificationEvent.builder().inboxEan(ean).negative(true).build()))
				.build()
		);
	}

    private String resolveLetterIdentifier(final String envelopeIdentifier, final String receiptOriginalLetterIdentifier) {
        return logService.getFirstByEnvelopeIdentifier(envelopeIdentifier)
                .map(MedcomLog::getLetterIdentifier)
                .orElse(receiptOriginalLetterIdentifier);
    }

}
