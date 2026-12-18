package dk.digitalidentity.medcommailbox.dao;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import dk.digitalidentity.medcommailbox.model.entity.InboxFolder;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;

import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MailDao extends JpaRepository<Mail, Long> {
	List<Mail> findByFolderAndDraftFalseOrderByReceivedDesc(Folder folder);

	@Query(value = "select count(1) from Mail m where m.folder=:folder " +
			"and m.read=false and (m.associatedIdentifier in :locationsNumbers)")
	long countUnreadForRootFolder(@Param("folder") final Folder folder,
								  @Param("locationsNumbers") final Set<String> locationsNumbers);

	@Query(value = "select count(1) from Mail m where m.folder=:folder and m.read=false")
	long countUnreadForRootFolder(@Param("folder") final Folder folder);

	long countByFolderAndDraftFalseAndReceivedNegativeReceiptTrue(Folder folder);
	long countByFolderAndDraftFalseAndReceivedNegativeReceiptTrueAndReadFalse(Folder folder);
	@Query(value = "select count(1) from Mail m where m.folder=:folder " +
			"and (m.associatedIdentifier in :locationsNumbers) and m.draft=false and m.receivedNegativeReceipt=true and m.read=false")
	long countByFolderAndDraftFalseAndReceivedNegativeReceiptTrueAndReadFalse(@Param("folder") final Folder folder,
																  @Param("locationsNumbers") final Set<String> locationsNumbers);

	long countByFolderAndInboxFolderAndDraftFalse(Folder folder, final InboxFolder inboxFolder);
	@Query(value = "select count(1) from Mail m where m.folder=:folder and m.inboxFolder=:inboxFolder " +
			"and (m.associatedIdentifier in :locationsNumbers) and m.draft=false")
	long countByFolderAndInboxFolderAndDraftFalse(@Param("folder") final Folder folder,
												  @Param("inboxFolder") final InboxFolder inboxFolder,
												  @Param("locationsNumbers") final Set<String> locationsNumbers);

	long countByFolderAndDraftFalseAndInboxFolderNull(final Folder folder);

	@Query(value = "select count(1) from Mail m where m.folder=:folder " +
			"and (m.associatedIdentifier in :locationsNumbers) and m.inboxFolder is null and m.draft=false")
	long countByFolderAndDraftFalseAndInboxFolderNull(@Param("folder") final Folder folder,
													  @Param("locationsNumbers") final Set<String> locationsNumbers);

	Mail findById(long id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from Mail m where m.id = :id")
	Mail findByIdForUpdate(@Param("id") long id);

	long deleteByDraftTrueAndCreatedBefore(LocalDateTime before);
	List<Mail> findByOriginalFolderAndDraftFalseAndS3FileKeyNotNull(Folder folder);
	@Query("select a from Mail a join MedcomLog l on l.envelopeIdentifier=:envelopeIdentifier and l.letterIdentifier=:letterIdentifier " +
			"where l.incomming=:incoming and a.envelopeIdentifier=:envelopeIdentifier and a.letterIdentifier=:letterIdentifier group by l.id")
	Mail findByEnvelopeIdentifierAndLetterIdentifierAndIncoming(@Param("envelopeIdentifier") String envelopeIdentifier,
																@Param("letterIdentifier") String letterIdentifier,
																@Param("incoming") Boolean incoming);
	List<Mail> findByDeletedDateBeforeAndFolder(LocalDate before, Folder folder);

	/** Beskederne i en tråd, afgrænset til den postkasse den åbnede besked hører til. */
	List<Mail> findByConversationIdAndAssociatedIdentifierAndDraftFalseAndFolderNot(
			String conversationId, String associatedIdentifier, Folder folder);

	Optional<Mail> findFirstByOriginalFolderAndReferencesObjectIdentifier(Folder originalFolder, @Param("objectIdentifier") final String objectIdentifier);


	// Svar og autosvar går til den der skrev, og siger intet om hvem afsenderen selv vælger at skrive til.
	@Query("SELECT m.recipient.id FROM Mail m WHERE m.associatedIdentifier = :senderEan AND m.originalFolder = dk.digitalidentity.medcommailbox.model.entity.enums.Folder.SENT"
			+ " AND m.draft = false AND m.answerTo IS NULL AND m.recipient IS NOT NULL AND m.sent >= :since"
			+ " GROUP BY m.recipient.id ORDER BY MAX(m.sent) DESC")
	List<Long> findRecipientIdsWrittenToBy(@Param("senderEan") String senderEan, @Param("since") LocalDateTime since, Pageable page);


	// Sendte beskeder har intet modtagelsestidspunkt
	@Modifying(clearAutomatically = true)
	@Query("update Mail m set m.folder=:deleted, m.deletedDate=:today where m.folder <> :deleted and m.draft=false " +
			"and m.associatedIdentifier=:associatedIdentifier and coalesce(m.received, m.sent) < :cutoff")
	int autoDelete(@Param("deleted") Folder deleted,
				   @Param("today") LocalDate today,
				   @Param("associatedIdentifier") String associatedIdentifier,
				   @Param("cutoff") LocalDateTime cutoff);
}
