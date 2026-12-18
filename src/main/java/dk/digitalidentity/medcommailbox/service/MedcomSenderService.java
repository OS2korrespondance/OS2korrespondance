package dk.digitalidentity.medcommailbox.service;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.controller.rest.korrespondance.CaseIdWrapper;
import dk.digitalidentity.medcommailbox.mapper.FhirCareCommunicationMapper;
import dk.digitalidentity.medcommailbox.model.entity.Binary;
import dk.digitalidentity.medcommailbox.model.entity.BinaryMessage;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.enums.MessageFormat;
import dk.digitalidentity.medcommailbox.mapper.EmessageMapper;
import dk.oio.rep.medcom_dk.xml.schemas._2012._03._28.BinaryLetter;
import dk.oio.rep.sundcom_dk.medcom_dk.xml.schemas._2006._07._01.Emessage;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.MessageHeader;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static dk.digitalidentity.medcommailbox.util.UuidDash.removeDashes;
import static org.apache.commons.lang3.StringUtils.isNotEmpty;

@Slf4j
@Service
@RequiredArgsConstructor
public class MedcomSenderService {
	private final EmessageMapper emessageMapper;
	private final FhirCareCommunicationMapper fhirMapper;
	private final FhirContext fhirContext;
	private final S3Service s3Service;
	private final MedcomLogService logService;
	private final MailService mailService;
	private final MedcomMailboxConfiguration configuration;
	private final FhirProfileValidationService validationService;
	private final MailThreadService mailThreadService;
	private final BinaryService binaryService;

	/** MR5.R/MR6.R og protokoltrin 3.3.4.1 siger 3; governance 020 siger 2. Afklares med MedCom. */
	public static final int MAX_RESENDS = 2;

	private static final DateTimeFormatter FILE_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss");

	// ── Public API ──────────────────────────────────────────────────────────

	/**
	 * Vores eget loft for en færdig besked. MedCom tillader 100 MB, men et bilag base64-kodes ind
	 * i bundlen og vokser en tredjedel, og konvolutten lægger mere oveni — så grænsen måles på
	 * summen af bilagene før kodningen.
	 */
	public static final long MAX_ATTACHMENT_BYTES = 70L * 1024 * 1024;

	@Transactional
	public void sendMessage(final Mail draft, final Sender sender) {
		rejectIfTooLarge(draft);
		if (configuration.isFhirEnabled()) {
			sendFhirMessage(draft, sender);
		} else {
			sendOioXmlMessage(draft, sender);
		}
	}

	@Transactional
	public void sendBinaryMessage(final Mail draft, Recipient recipient, final Sender sender) {
		final BinaryMessage binaryMessage = draft.getBinaryMessage();
		binaryMessage.setPatient(draft.getPatient());
		binaryMessage.setIncomming(false);
		binaryMessage.setRecipient(recipient);
		dk.oio.rep.medcom_dk.xml.schemas._2012._03._28.Emessage binary = emessageMapper.fromBinaryToMessage(binaryMessage, sender);
		final EmessageMapper.ToXmlResult binResult = emessageMapper.binaryToXML(binary);
		if (binResult == null || StringUtils.isEmpty(binResult.xml())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Kunne ikke omdanne beskeden til xml, den blev derfor ikke sendt");
		}
		final String uuid = UUID.randomUUID().toString();
		final String fileName = uuid + "_" + draft.getSent().format(FILE_DATE_FORMAT);
		s3Service.upload(configuration.getS3().getOutDirectory(), fileName + ".xml", getOioXmlBytes(binResult.xml()));
		binaryMessage.setEnvelopeIdentifier(binResult.envelopeIdentifier());
		binaryMessage.setLetterIdentifier(binResult.letterIdentifier());

		// Remove the data so we can save to the medcom log
		binary.getHistopathologyReportsAndBinaryLettersAndLocalElements().stream()
				.map(m -> (BinaryLetter) m)
				.flatMap(m -> m.getBinaryObjects().stream())
				.forEach(b -> b.setObjectBase64Encoded(""));
		final EmessageMapper.ToXmlResult xmlWithoutData = emessageMapper.binaryToXML(binary);
		logOutgoing(xmlWithoutData.xml(), binResult.envelopeIdentifier(), binResult.letterIdentifier(), MessageFormat.OIOXML);
	}

	// ── OIOXML sending ─────────────────────────────────────────────────────

	private void sendOioXmlMessage(final Mail draft, final Sender sender) {
		final Emessage emessage = emessageMapper.fromMailToEmessage(draft, sender);
		EmessageMapper.ToXmlResult result = emessageMapper.toXML(emessage);
		if (result == null || StringUtils.isEmpty(result.xml())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Kunne ikke omdanne beskeden til xml, den blev derfor ikke sendt");
		}
		String uuid = UUID.randomUUID().toString();
		String fileName = uuid + "_" + draft.getSent().format(FILE_DATE_FORMAT);
		String key = s3Service.upload(configuration.getS3().getOutDirectory(), fileName + ".xml", getOioXmlBytes(result.xml()));
		draft.setEnvelopeIdentifier(result.envelopeIdentifier());
		draft.setLetterIdentifier(result.letterIdentifier());
		draft.setS3FileKey(key);
		archiveOioXmlMessage(draft, emessage, fileName);
		logOutgoing(result.xml(), result.envelopeIdentifier(), result.letterIdentifier(), MessageFormat.OIOXML);
	}

	// ── FHIR sending ────────────────────────────────────────────────────────

	private void sendFhirMessage(final Mail draft, final Sender sender) {
		Map<String, byte[]> newAttachmentData = loadAttachmentData(draft);

		Bundle bundle;
		if (draft.getAnswerTo() != null) {
			Bundle previousBundle = loadPreviousBundle(draft.getAnswerTo());
			bundle = fhirMapper.fromMailToCareCommunicationReply(draft, sender, newAttachmentData, previousBundle);
		} else if (draft.getForwardedFrom() != null) {
			Bundle previousBundle = loadPreviousBundle(draft.getForwardedFrom());
			bundle = fhirMapper.fromMailToCareCommunicationForward(draft, sender, newAttachmentData,
					previousBundle, loadThreadAttachmentData(draft.getForwardedFrom()));
		} else {
			bundle = fhirMapper.fromMailToCareCommunication(draft, sender, newAttachmentData);
		}

		rejectIfInvalid(bundle);

		String fhirXml = fhirContext.newXmlParser().setPrettyPrint(false).encodeResourceToString(bundle);
		if (StringUtils.isEmpty(fhirXml)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
					"Kunne ikke omdanne beskeden til FHIR XML, den blev derfor ikke sendt");
		}

		String uuid = UUID.randomUUID().toString();
		String fileName = uuid + "_" + draft.getSent().format(FILE_DATE_FORMAT);
		byte[] xmlBytes = fhirXml.getBytes(StandardCharsets.UTF_8);
		String key = s3Service.upload(configuration.getS3().getOutDirectory(), fileName + ".xml", xmlBytes);

		draft.setEnvelopeIdentifier(bundle.getId());
		draft.setLetterIdentifier(extractMessageHeaderId(bundle));
		draft.setS3FileKey(key);

		// Uden afsnit på den afsendte besked mangler vores eget svar i tråden, indtil modparten
		// sender det tilbage i deres næste besked.
		draft.getPayloads().clear();
		fhirMapper.payloadsFrom(bundle).forEach(payload -> {
			payload.setMail(draft);
			draft.getPayloads().add(payload);
		});
		if (draft.getConversationId() == null) {
			draft.setConversationId(fhirMapper.conversationIdOf(bundle));
		}
		// Kladden kender ikke altid de specifikke parter mapperen vælger, fx på autosvar og svar i tråde fra før V1_41.
		draft.setSpecificRecipient(fhirMapper.specificRecipientOf(bundle));
		draft.setSpecificSender(fhirMapper.specificSenderOf(bundle));

		mailService.toArchive(draft, fileName, xmlBytes);
		logOutgoing(fhirXml, draft.getEnvelopeIdentifier(), draft.getLetterIdentifier(), MessageFormat.FHIR);
	}


	/** Fejler uploaden må det ikke rulle kvitteringen tilbage; så ville AR-filen aldrig blive behandlet igen. */
	public void resendFhirMessage(final String envelopeIdentifier, final String letterIdentifier) {
		try {
			MedcomLog sentLog = logService.getByEnvelopeIdentifierAndLetterIdentifier(envelopeIdentifier, letterIdentifier)
					.orElseThrow(() -> new IllegalStateException("No log to resend from"));
			Bundle bundle = fhirMapper.parseBundle(logService.messageOf(sentLog));
			fhirMapper.prepareResend(bundle);
			String fhirXml = fhirContext.newXmlParser().setPrettyPrint(false).encodeResourceToString(bundle);
			String fileName = UUID.randomUUID() + "_" + LocalDateTime.now().format(FILE_DATE_FORMAT);
			s3Service.upload(configuration.getS3().getOutDirectory(), fileName + ".xml",
					fhirXml.getBytes(StandardCharsets.UTF_8));

			sentLog.setResendCount(sentLog.getResendCount() + 1);
			sentLog.setLastSentTts(LocalDateTime.now());
			logService.save(sentLog);
			log.info("Resent message {}, attempt {}",
					letterIdentifier, sentLog.getResendCount());
		}
		catch (final Exception e) {
			log.error("Could not resend message {}: {}",
					letterIdentifier, e.getMessage(), e);
		}
	}

	private Bundle loadPreviousBundle(Mail previousMail) {
		MedcomLog log = logService.getByEnvelopeIdentifierAndLetterIdentifier(
						previousMail.getEnvelopeIdentifier(),
						previousMail.getLetterIdentifier())
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
						"Kunne ikke finde tidligere FHIR-bundle for besked id " + previousMail.getId()));
		return fhirMapper.parseBundle(logService.messageOf(log));
	}

	/** Et svar bærer tidligere bilag uden data, så filerne hentes fra de beskeder i tråden der bar dem. */
	private Map<String, byte[]> loadThreadAttachmentData(Mail sourceMail) {
		Map<String, byte[]> result = new HashMap<>();
		mailThreadService.filesInThread(sourceMail).forEach((payloadIdentifier, ref) -> {
			try {
				// Nøglen afhænger af om filen er modtaget eller lagt op, og af kryptering; kun Binary kender den.
				Binary binary = binaryService.findByIdentifier(ref.getObjectIdentifier()).orElse(null);
				byte[] data = binary != null ? s3Service.downloadBytes(binary.getS3FileKey()) : null;
				if (data != null) {
					result.put(payloadIdentifier, data);
				} else {
					log.warn("Historical attachment '{}' for forward not found", ref.getFilename());
				}
			} catch (IOException e) {
				log.warn("Could not load historical attachment '{}' for forward: {}", ref.getFilename(), e.getMessage());
			}
		});
		return result;
	}

	/**
	 * Protokoltrin 3.4.1.17: beskeden skal valideres mod profilerne inden den sendes.
	 */
	private void rejectIfInvalid(Bundle bundle) {
		List<String> fejl = validationService.findErrors(bundle);
		if (fejl.isEmpty()) {
			return;
		}
		log.error("Outgoing FHIR message failed profile validation with {} error(s): {}", fejl.size(), fejl);
		throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
				"Beskeden overholder ikke MedComs profiler og blev derfor ikke sendt: " + fejl.getFirst());
	}

	/**
	 * Grænsen gælder beskeden, ikke den enkelte fil: bilag lægges op ét ad gangen, så flere
	 * lovlige uploads kan tilsammen blive til en besked der ikke kan afleveres.
	 */
	private void rejectIfTooLarge(Mail draft) {
		if (draft.getBinaryMessage() == null) {
			return;
		}
		long bytes = draft.getBinaryMessage().getBinaries().stream()
				.map(Binary::getOriginalSize)
				.filter(Objects::nonNull)
				.mapToLong(Long::longValue)
				.sum();
		if (bytes > MAX_ATTACHMENT_BYTES) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, String.format(
					"Beskedens bilag fylder %d MB, og grænsen er %d MB. Fjern et bilag eller send dem i flere beskeder.",
					Math.ceilDiv(bytes, 1024 * 1024), MAX_ATTACHMENT_BYTES / 1024 / 1024));
		}
	}

	/**
	 * Loads attachment binary data from S3 for inclusion in a FHIR CareCommunication bundle.
	 * In FHIR, attachments are sent inline rather than as separate BinaryLetter messages.
	 */
	private Map<String, byte[]> loadAttachmentData(Mail draft) {
		Map<String, byte[]> attachmentData = new HashMap<>();
		if (draft.getBinaryMessage() == null) {
			return attachmentData;
		}
		for (Binary binary : draft.getBinaryMessage().getBinaries()) {
			try {
				byte[] data = s3Service.downloadBytes(binary.getS3FileKey());
				attachmentData.put(removeDashes(binary.getIdentifier()), data);
			} catch (IOException e) {
				log.error("Failed to load attachment {}: {}", binary.getIdentifier(), e.getMessage());
				throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
						"Kunne ikke hente vedhæftning til afsendelse");
			}
		}
		return attachmentData;
	}

	private String extractMessageHeaderId(Bundle bundle) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(MessageHeader.class::isInstance)
				.map(resource -> resource.getId())
				.findFirst()
				.orElse(bundle.getId());
	}

	// ── Shared helpers ──────────────────────────────────────────────────────

	private void logOutgoing(String xml, String envelopeIdentifier, String letterIdentifier, MessageFormat messageFormat) {
		MedcomLog medcomLog = new MedcomLog();
		medcomLog.setMailTts(LocalDateTime.now());
		medcomLog.setLastSentTts(LocalDateTime.now());
		logService.setMessage(medcomLog, xml);
		medcomLog.setEnvelopeIdentifier(envelopeIdentifier);
		medcomLog.setLetterIdentifier(letterIdentifier);
		medcomLog.setIncomming(false);
		medcomLog.setMessageFormat(messageFormat);
		logService.save(medcomLog);
	}

	private void archiveOioXmlMessage(final Mail draft, final Emessage emessage, final String fileName) {
		if (isNotEmpty(draft.getCaseId())) {
			emessage.getClinicalEmailsAndLaboratoryAnalysisFilesAndLaboratoryRequests().add(new CaseIdWrapper(draft.getCaseId()));
		}
		final EmessageMapper.ToXmlResult archiveXmlResult = emessageMapper.toXML(emessage);
		mailService.toArchive(draft, fileName, getOioXmlBytes(archiveXmlResult.xml()));
	}

	private static byte[] getOioXmlBytes(final String xml) {
		return xml.getBytes(StandardCharsets.ISO_8859_1);
	}

}
