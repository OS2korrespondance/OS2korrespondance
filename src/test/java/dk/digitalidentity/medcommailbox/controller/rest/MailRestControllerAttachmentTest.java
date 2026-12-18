package dk.digitalidentity.medcommailbox.controller.rest;

import dk.digitalidentity.medcommailbox.TestContainersConfiguration;
import dk.digitalidentity.medcommailbox.dao.MailDao;
import dk.digitalidentity.medcommailbox.model.entity.Binary;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.Status;
import dk.digitalidentity.medcommailbox.service.S3Service;
import dk.digitalidentity.medcommailbox.session.UserSession;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@SpringBootTest
@Import(TestContainersConfiguration.class)
@ActiveProfiles("test")
class MailRestControllerAttachmentTest {
	@Autowired
	private MailRestController controller;
	@Autowired
	private MailDao mailDao;
	@Autowired
	private UserSession userSession;
	@Autowired
	private TransactionTemplate transactionTemplate;
	@Autowired
	private EntityManagerFactory entityManagerFactory;
	@MockitoBean
	private S3Service s3Service;

	private final MockHttpSession session = new MockHttpSession();

	@Test
	void concurrentPreloadsKeepEveryAttachment() throws Exception {
		final long draftId = mailDao.save(draft()).getId();
		inRequest(() -> userSession.registerDraft(draftId));

		final CountDownLatch firstUploading = new CountDownLatch(1);
		final CountDownLatch secondUploading = new CountDownLatch(1);
		when(s3Service.upload(any(), eq("første.pdf"), any())).thenAnswer(invocation -> {
			firstUploading.countDown();
			// Uden lås når den anden request hertil, før den første har gemt kladden
			secondUploading.await(1, TimeUnit.SECONDS);
			return "bin/første.pdf";
		});
		when(s3Service.upload(any(), eq("anden.pdf"), any())).thenAnswer(invocation -> {
			secondUploading.countDown();
			return "bin/anden.pdf";
		});

		final ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			final Future<?> first = executor.submit(() -> preload(draftId, "første.pdf"));
			if (!firstUploading.await(10, TimeUnit.SECONDS)) {
				first.get(10, TimeUnit.SECONDS);
				fail("Første request nåede ikke til upload");
			}
			final Future<?> second = executor.submit(() -> preload(draftId, "anden.pdf"));
			first.get(10, TimeUnit.SECONDS);
			second.get(10, TimeUnit.SECONDS);
		} finally {
			executor.shutdownNow();
		}

		final List<String> keys = transactionTemplate.execute(status -> mailDao.findById(draftId)
				.getBinaryMessage().getBinaries().stream()
				.map(Binary::getS3FileKey)
				.toList());
		assertThat(keys).containsExactlyInAnyOrder("bin/første.pdf", "bin/anden.pdf");
	}

	private void preload(final long draftId, final String fileName) {
		final String content = Base64.getEncoder().encodeToString("%PDF".getBytes());
		inRequest(() -> {
			try {
				controller.addPreloadedAttachment(draftId, new MailRestController.PreloadedAttachmentDTO(fileName, content));
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
	}

	// Som en rigtig request: open-in-view er slået til i drift
	private void inRequest(final Runnable action) {
		final MockHttpServletRequest request = new MockHttpServletRequest();
		request.setSession(session);
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
		SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("bruger", null, "ROLE_USER"));
		final EntityManager entityManager = entityManagerFactory.createEntityManager();
		TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(entityManager));
		try {
			action.run();
		} finally {
			TransactionSynchronizationManager.unbindResource(entityManagerFactory);
			entityManager.close();
			SecurityContextHolder.clearContext();
			RequestContextHolder.resetRequestAttributes();
		}
	}

	private static Mail draft() {
		final Mail mail = new Mail();
		mail.setDraft(true);
		mail.setSubject("Emne");
		mail.setContent("Indhold");
		mail.setFolder(Folder.SENT);
		mail.setOriginalFolder(Folder.SENT);
		mail.setStatus(Status.DONE);
		mail.setCreated(LocalDateTime.now());
		return mail;
	}
}
