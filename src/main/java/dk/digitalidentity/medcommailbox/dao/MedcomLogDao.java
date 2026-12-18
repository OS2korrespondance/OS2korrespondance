package dk.digitalidentity.medcommailbox.dao;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import dk.digitalidentity.medcommailbox.model.entity.enums.MessageFormat;

import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;

public interface MedcomLogDao extends JpaRepository<MedcomLog, Long> {
	Optional<MedcomLog> findByIncommingTrueAndEnvelopeIdentifierAndLetterIdentifier(String envelopeIdentifier, String letterIdentifier);
	Optional<MedcomLog> findFirstByIncommingTrueAndLetterIdentifier(String letterIdentifier);
	Optional<MedcomLog> findFirstByEnvelopeIdentifierAndLetterIdentifierOrderByIdDesc(String envelopeIdentifier, String letterIdentifier);
	Optional<MedcomLog> findFirstByEnvelopeIdentifier(final String envelopeIdentifier);
	Optional<MedcomLog> findFirstByLetterIdentifier(final String letterIdentifier);
	MedcomLog findByReceiptS3FileKey(String receiptS3FileKey);
	List<MedcomLog> findAllByIncommingOrderByIdDesc(boolean incomming);
	MedcomLog findById(long id);
    List<MedcomLog> findByMailTtsBeforeOrReceiptTtsBefore(LocalDateTime deleteBeforeDate, LocalDateTime deleteBeforeDate2);

	/** Afsendte beskeder der stadig venter på kvittering. Rækker uden lastSentTts er fra før feltet fandtes. */
	@Query("""
			select l from MedcomLog l
			where l.incomming = false
			  and l.messageFormat = :format
			  and l.receiptType is null
			  and l.resendCount < :maxResends
			  and l.lastSentTts < :sentBefore
			""")
	List<MedcomLog> findAwaitingAcknowledgement(@Param("format") MessageFormat format,
			@Param("maxResends") int maxResends, @Param("sentBefore") LocalDateTime sentBefore);

	List<MedcomLog> findAllByIncommingFalseAndReceiptTypeIsNullAndGrayReceiptAlarmSentFalseAndMailTtsBefore(LocalDateTime threshold);
}
