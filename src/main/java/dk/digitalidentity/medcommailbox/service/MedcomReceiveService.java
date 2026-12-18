package dk.digitalidentity.medcommailbox.service;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.mapper.FhirAcknowledgementMapper;
import dk.digitalidentity.medcommailbox.mapper.AbstractFhirMapper;
import dk.digitalidentity.medcommailbox.model.entity.FailedS3Key;
import dk.digitalidentity.medcommailbox.service.receivers.MedcomReceiver;
import dk.digitalidentity.medcommailbox.service.receivers.exceptions.TransientFailure;
import dk.oio.rep.sundcom_dk.medcom_dk.xml.schemas._2005._08._07.Emessage;
import dk.oio.rep.sundcom_dk.medcom_dk.xml.schemas._2005._08._07.NegativeReceipt;
import dk.oio.rep.sundcom_dk.medcom_dk.xml.schemas._2005._08._07.NegativeVansReceipt;
import dk.oio.rep.sundcom_dk.medcom_dk.xml.schemas._2005._08._07.PositiveReceipt;
import jakarta.xml.bind.Unmarshaller;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Bundle;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

@Slf4j
@Component
public class MedcomReceiveService {
	@Autowired
	private MedcomMailboxConfiguration configuration;
	@Autowired
	private Unmarshaller unmarshaller;
	@Autowired
	private FhirContext fhirContext;
	@Autowired
	private FailedS3KeyService failedS3KeyService;
	@Autowired
	private S3Service s3Service;
	@Autowired
	private ReceiptHandler receiptService;
	@Autowired
	private MedcomSenderService senderService;
	@Autowired
	private List<MedcomReceiver> receivers;

    public void receive() {
        final List<String> s3Keys = s3Service.getFileKeysFromFolder(configuration.getS3().getInDirectory());
        s3Keys.stream()
                .filter(MedcomReceiveService::isMessageFile)
                .filter(s3Key -> receivers.stream().noneMatch(r -> r.isHandled(s3Key)))
                .filter(s3Key -> failedS3KeyService.getByS3FileKey(s3Key) == null)
                .map(this::loadMessage)
                .filter(Objects::nonNull)
                .forEach(medcomXml -> {
                    if (isReceipt(medcomXml)) {
                        handleReceipt(medcomXml);
					} else {
						receivers.stream()
								.filter(r -> r.supports(medcomXml))
								.findFirst()
								.ifPresentOrElse(
									r -> handle(medcomXml, r),
									() -> {
										log.error("No receiver supports message {}, marking as failed", medcomXml.getS3Key());
										failMedcomFile(medcomXml);
									}
								);
					}
                });
    }

	/** One unreadable receipt used to abort the whole run, leaving the remaining files unprocessed. */
	private void handleReceipt(final MedcomReceiver.MedcomXml medcomXml) {
		try {
			receiptService.handleReceipt(medcomXml)
					.ifPresent(receiptResult -> {
						if (receivers.stream().noneMatch(r -> r.handleReceipt(receiptResult))) {
							failMedcomFile(medcomXml);
						} else {
							s3Service.delete(medcomXml.getS3Key());// cleanup
							if (receiptResult.isResendRequested()) {
								senderService.resendFhirMessage(receiptResult.getEnvelopeIdentifier(),
										receiptResult.getLetterIdentifier());
							}
						}
					});
		}
		catch (final Exception e) {
			log.error("Failed to handle receipt {}: {}", medcomXml.getS3Key(), e.getMessage(), e);
			failMedcomFile(medcomXml);
		}
	}

    private void handle(MedcomReceiver.MedcomXml medcomXml, MedcomReceiver r) {
        try {
            r.handle(medcomXml);
            s3Service.delete(medcomXml.getS3Key());// cleanup
        } catch (final Exception ex) {
            if (TransientFailure.isTransient(ex)) {
                // Our infrastructure, not the sender's message. Say nothing and leave the file in
                // the in-directory: the next scheduled run picks it up again. A negative receipt
                // here would tell the sender their valid message is permanently broken, and the
                // failed-key marker it writes would keep us from ever looking at the file again.
                log.error("Infrastructure failure while processing {} - leaving it for the next run",
                        medcomXml.getS3Key(), ex);
                return;
            }
            log.error("Failed to process {}", medcomXml.getS3Key(), ex);
            r.negativeReceipt(medcomXml, ex);
        }
    }

    private void failMedcomFile(final MedcomReceiver.MedcomXml medcomXml) {
        FailedS3Key failedS3Key = new FailedS3Key();
        failedS3Key.setS3FileKey(medcomXml.getS3Key());
        failedS3KeyService.save(failedS3Key);
    }

	private boolean isReceipt(final MedcomReceiver.MedcomXml medcomXml) {
		// OIOXML receipts in the 2005 namespace
		if (medcomXml.getParsedValue() instanceof Emessage emessage) {
			for (Object obj : emessage.getHospitalReferralsAndDischargeLettersAndOutPatientDischargeLetters()) {
				if (obj instanceof NegativeReceipt || obj instanceof NegativeVansReceipt || obj instanceof PositiveReceipt) {
					return true;
				}
			}
		}

		// FHIR Acknowledgement
		if (medcomXml.getParsedValue() instanceof Bundle bundle) {
			return FhirAcknowledgementMapper.isAcknowledgement(bundle);
		}

		return false;
	}

	/**
	 * Loads and parses a message file from S3. Detects the format (OIOXML or FHIR)
	 * based on file content and parses accordingly.
	 * XML files containing a FHIR Bundle namespace are also detected as FHIR.
	 * All other XML is parsed via JAXB as OIOXML.
	 */
	private MedcomReceiver.MedcomXml loadMessage(final String s3Key) {
		final byte[] content;
		try {
			content = s3Service.downloadBytes(s3Key);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
		if (content != null && VansEnvelopeReceipt.isVansEnvelope(content)) {
			handleVansEnvelope(s3Key, content);
			return null;
		}

		try {
			Object parsed = parseContent(content, s3Key);
			return MedcomReceiver.MedcomXml.builder()
					.fileContents(content)
					.parsedValue(parsed)
					.s3Key(s3Key)
					.build();
		} catch (Exception e) {
			log.error("Failed to parse message for file with key {}. Error: {}", s3Key, e.getMessage());
			FailedS3Key failed = new FailedS3Key();
			failed.setS3FileKey(s3Key);
			failedS3KeyService.save(failed);
			log.error("Failed to parse {} please take action", s3Key);
		}
		return null;
	}

	private Object parseContent(byte[] content, String s3Key) throws Exception {
		String head = head(content);
		if (isFhirJson(head)) {
			log.info("Detected FHIR JSON format for {}", s3Key);
			return fhirContext.newJsonParser()
					.parseResource(Bundle.class, new String(content, StandardCharsets.UTF_8));
		}
		if (isFhirXml(head)) {
			log.info("Detected FHIR XML format for {}", s3Key);
			return fhirContext.newXmlParser()
					.parseResource(Bundle.class, new String(content, StandardCharsets.UTF_8));
		}

		// Default: OIOXML via JAXB
		return unmarshaller.unmarshal(new ByteArrayInputStream(content));
	}

	/**
	 * Whether an S3 key is one of ours to read.
	 * <p>
	 * FHIR messages come in either serialisation and the sender picks, so a message can as legitimately
	 * be named {@code .json} as {@code .xml}. Admitting only XML meant a JSON message was skipped here
	 * and never processed at all — no acknowledgement, no failure, nothing in the log to say it had
	 * been seen. The format is then settled by the content, not by the name.
	 */
	private static boolean isMessageFile(String s3Key) {
		String key = s3Key.endsWith(".encrypted")
				? s3Key.substring(0, s3Key.length() - ".encrypted".length())
				: s3Key;
		return key.endsWith(".xml") || key.endsWith(".json");
	}

	/** The start of the content, so format detection does not scan a large file. */
	private static String head(byte[] content) {
		return new String(content, 0, Math.min(content.length, 1000), StandardCharsets.UTF_8);
	}

	/** Checks if XML content contains the FHIR Bundle namespace. */
	private static boolean isFhirXml(String head) {
		return head.contains("http://hl7.org/fhir");
	}

	/**
	 * Checks if the content is a FHIR resource serialised as JSON.
	 * <p>
	 * The standard allows either serialisation and the sender picks. Detection cannot reuse the XML
	 * rule: a JSON bundle need not mention {@code http://hl7.org/fhir} anywhere — MedCom's own JSON
	 * test data does not — so it would fall through to the OIOXML unmarshaller and fail there instead.
	 * The rule is shared with {@link AbstractFhirMapper#isFhirJson} so the two cannot drift: what the
	 * intake accepts and what the parser reads have to be the same set.
	 */
	private static boolean isFhirJson(String head) {
		return AbstractFhirMapper.isFhirJson(head);
	}

    /** Id'erne er operatørens egne fra konverteringen og kan ikke matches; modtagerens kvittering kommer ad normal vej. */
    private void handleVansEnvelope(final String s3Key, final byte[] xml) {
        VansEnvelopeReceipt receipt;
        try {
            receipt = VansEnvelopeReceipt.parse(xml);
        } catch (Exception e) {
            receipt = new VansEnvelopeReceipt(false, "unreadable envelope: " + e.getMessage(), null);
        }
        if (receipt.positive()) {
            log.info("Deleting positive VANS transport receipt {}", s3Key);
            s3Service.delete(s3Key);
            return;
        }
        FailedS3Key failed = new FailedS3Key();
        failed.setS3FileKey(s3Key);
        failedS3KeyService.save(failed);
        log.error("VANS envelope {} is not a positive receipt and cannot be matched to a sent message. Sender: {}, error: {}. Please take action",
                s3Key, receipt.sender(), receipt.error());
    }

}
