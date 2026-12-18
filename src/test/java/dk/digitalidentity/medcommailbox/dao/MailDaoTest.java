package dk.digitalidentity.medcommailbox.dao;

import dk.digitalidentity.medcommailbox.TestContainersConfiguration;
import dk.digitalidentity.medcommailbox.config.DataTablesConfiguration;
import dk.digitalidentity.medcommailbox.config.FlywayConfiguration;
import dk.digitalidentity.medcommailbox.config.JpaConfiguration;
import dk.digitalidentity.medcommailbox.datatables.MailDatatableDao;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.Status;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ TestContainersConfiguration.class, JpaConfiguration.class, DataTablesConfiguration.class, FlywayConfiguration.class })
class MailDaoTest {
	private static final String EAN = "5790000000001";

	@Autowired
	private MailDao mailDao;
	@Autowired
	private MailDatatableDao mailDatatableDao;
	@Autowired
	private TestEntityManager entityManager;

	@Test
	void autoDeleteMovesUnreadAndSentMailsOlderThanCutoff() {
		final LocalDateTime cutoff = LocalDateTime.now().minusDays(30);
		final LocalDate earlierDeletion = LocalDate.now().minusDays(10);
		final Mail oldUnread = mailDao.save(mail(Folder.INBOX, cutoff.minusDays(1), null));
		final Mail oldSent = mailDao.save(mail(Folder.SENT, null, cutoff.minusDays(1)));
		final Mail recent = mailDao.save(mail(Folder.INBOX, cutoff.plusDays(1), null));
		final Mail draft = mail(Folder.SENT, null, cutoff.minusDays(1));
		draft.setDraft(true);
		mailDao.save(draft);
		final Mail alreadyDeleted = mail(Folder.DELETED, cutoff.minusDays(1), null);
		alreadyDeleted.setDeletedDate(earlierDeletion);
		mailDao.save(alreadyDeleted);

		assertThat(mailDao.autoDelete(Folder.DELETED, LocalDate.now(), EAN, cutoff)).isEqualTo(2);

		entityManager.clear();
		assertThat(mailDao.findById(oldUnread.getId()).getFolder()).isEqualTo(Folder.DELETED);
		assertThat(mailDao.findById(oldSent.getId()).getFolder()).isEqualTo(Folder.DELETED);
		assertThat(mailDao.findById(recent.getId()).getFolder()).isEqualTo(Folder.INBOX);
		assertThat(mailDao.findById(draft.getId()).getFolder()).isEqualTo(Folder.SENT);
		// Genflyttes den, udskydes den endelige sletning i det uendelige
		assertThat(mailDao.findById(alreadyDeleted.getId()).getDeletedDate()).isEqualTo(earlierDeletion);
	}

	@Test
	void mailboxListShowsAMailWithoutPatient() {
		final Mail withoutPatient = mailDao.save(mail(Folder.INBOX, LocalDateTime.now(), null));
		entityManager.flush();

		assertThat(mailDatatableDao.findById(withoutPatient.getId()))
				.hasValueSatisfying(row -> assertThat(row.getPatientCprDisplay()).isEmpty());
	}

	private static Mail mail(final Folder folder, final LocalDateTime received, final LocalDateTime sent) {
		final Mail mail = new Mail();
		mail.setSubject("Emne");
		mail.setContent("Indhold");
		mail.setFolder(folder);
		mail.setOriginalFolder(folder);
		mail.setStatus(Status.DONE);
		mail.setCreated(LocalDateTime.now());
		mail.setReceived(received);
		mail.setSent(sent);
		mail.setAssociatedIdentifier(EAN);
		return mail;
	}
}
