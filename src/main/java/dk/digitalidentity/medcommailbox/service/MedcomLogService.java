package dk.digitalidentity.medcommailbox.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAmount;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dk.digitalidentity.medcommailbox.model.entity.enums.MessageFormat;
import java.util.Optional;
import java.util.UUID;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.dao.MedcomLogDao;
import dk.digitalidentity.medcommailbox.dao.ReceivedReceiptDao;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.ReceivedReceipt;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReceiptType;
import dk.digitalidentity.medcommailbox.util.DurationUtil;
import jakarta.transaction.Transactional;

@Slf4j
@Service
public class MedcomLogService {
	
	/**
	 * En besked med bilag bliver hurtigt større end MariaDBs max_allowed_packet, og så ryger
	 * forbindelsen midt i insertet. Store beskeder lægges derfor i S3, og loggen bærer nøglen.
	 */
	private static final int MAX_INLINE_LENGTH = 1024 * 1024;

	@Autowired
	private MedcomLogDao logDao;

	@Autowired
	private ReceivedReceiptDao receivedReceiptDao;

	@Autowired
	private S3Service s3Service;

	@Autowired
	private MedcomMailboxConfiguration configuration;

	/** Sætter beskeden på loggen — i rækken hvis den er lille nok, ellers i S3. */
	public void setMessage(MedcomLog log, String xml) {
		if (xml == null || xml.length() <= MAX_INLINE_LENGTH) {
			log.setMailXml(xml);
			return;
		}
		String name = UUID.randomUUID() + ".xml";
		log.setMailS3FileKey(s3Service.upload(configuration.getS3().getBinDirectory(), name,
				xml.getBytes(StandardCharsets.UTF_8)));
		log.setMailXml(null);
	}

	/** Beskeden bag loggen, uanset om den ligger i rækken eller i S3. */
	public String messageOf(MedcomLog log) {
		if (log.getMailS3FileKey() == null) {
			return log.getMailXml();
		}
		try {
			// downloadBytes svarer null når objektet ikke findes, i stedet for at kaste.
			byte[] besked = s3Service.downloadBytes(log.getMailS3FileKey());
			if (besked == null) {
				throw new IllegalStateException("Beskeden " + log.getMailS3FileKey() + " findes ikke i S3");
			}
			return new String(besked, StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new IllegalStateException("Kunne ikke hente besked " + log.getMailS3FileKey(), e);
		}
	}
	
	public List<MedcomLog> getAll() {
		return logDao.findAll();
	}
	
	public List<MedcomLog> getByIncomming(boolean incomming) {
		return logDao.findAllByIncommingOrderByIdDesc(incomming);
	}
	
	public Optional<MedcomLog> getByIncommingTrueAndEnvelopeIdentifierAndLetterIdentifier(String envelopeIdentifier, String letterIdentifier) {
		return logDao.findByIncommingTrueAndEnvelopeIdentifierAndLetterIdentifier(envelopeIdentifier, letterIdentifier);
	}

	/** FHIR-stien: konvolutten indgår ikke, da en gensendelse bærer nyt Bundle.id. */
	public Optional<MedcomLog> getIncomingByLetterIdentifier(String letterIdentifier) {
		return logDao.findFirstByIncommingTrueAndLetterIdentifier(letterIdentifier);
	}

	public Optional<MedcomLog> getByEnvelopeIdentifierAndLetterIdentifier(String envelopeIdentifier, String letterIdentifier) {
		return logDao.findFirstByEnvelopeIdentifierAndLetterIdentifierOrderByIdDesc(envelopeIdentifier, letterIdentifier);
	}

	public Optional<MedcomLog> getFirstByEnvelopeIdentifier(String envelopeIdentifier) {
		return logDao.findFirstByEnvelopeIdentifier(envelopeIdentifier);
	}

	public MedcomLog getByReceiptS3FileKey(String receiptS3FileKey) {
		return logDao.findByReceiptS3FileKey(receiptS3FileKey);
	}
	
	public MedcomLog getById(long id) {
		return logDao.findById(id);
	}
	
	public MedcomLog save(MedcomLog log) {
		return logDao.save(log);
	}

	public void addReceivedReceipt(MedcomLog log, ReceiptType type, String reason, String s3Key, String xml) {
		ReceivedReceipt receipt = new ReceivedReceipt();
		receipt.setLog(log);
		receipt.setReceivedTts(LocalDateTime.now());
		receipt.setReceiptType(type);
		receipt.setNegativeReceiptReason(reason);
		receipt.setReceiptS3FileKey(s3Key);
		receipt.setReceiptXml(xml);
		receivedReceiptDao.save(receipt);
	}

	public List<ReceivedReceipt> getReceivedReceipts(MedcomLog log) {
		return receivedReceiptDao.findByLogOrderByReceivedTtsAscIdAsc(log);
	}

	public Map<Long, List<ReceivedReceipt>> getReceivedReceiptsByLogId() {
		return receivedReceiptDao.findByLogIncommingFalse().stream()
				.collect(Collectors.groupingBy(receipt -> receipt.getLog().getId()));
	}

	public List<MedcomLog> getUnalarmedGrayReceipts(LocalDateTime threshold) {
		return logDao.findAllByIncommingFalseAndReceiptTypeIsNullAndGrayReceiptAlarmSentFalseAndMailTtsBefore(threshold);
	}

	@Transactional
	public void deleteOldLogs(String deleteAfter) {
		TemporalAmount amount = DurationUtil.parse(deleteAfter);
		LocalDateTime dateNow = LocalDateTime.now();
		LocalDateTime deleteBeforeDate = dateNow.minus(amount);

		List<MedcomLog> oldLogs = logDao.findByMailTtsBeforeOrReceiptTtsBefore(deleteBeforeDate, deleteBeforeDate);
		// En stor besked ligger i S3, og rækken er det eneste der peger på den.
		oldLogs.stream().map(MedcomLog::getMailS3FileKey).filter(key -> key != null).forEach(s3Service::delete);
		logDao.deleteAll(oldLogs);
	}

	public List<MedcomLog> getAwaitingAcknowledgement(final LocalDateTime sentBefore, final int maxResends) {
		return logDao.findAwaitingAcknowledgement(MessageFormat.FHIR, maxResends, sentBefore);
	}

	public Optional<MedcomLog> getFirstByLetterIdentifier(String letterIdentifier) {
		return logDao.findFirstByLetterIdentifier(letterIdentifier);
	}
}
