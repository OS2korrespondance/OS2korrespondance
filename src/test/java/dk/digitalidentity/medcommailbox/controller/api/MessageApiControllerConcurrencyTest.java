package dk.digitalidentity.medcommailbox.controller.api;

import dk.digitalidentity.medcommailbox.dao.ApiMessageDao;
import dk.digitalidentity.medcommailbox.model.entity.ApiMessage;
import dk.digitalidentity.medcommailbox.service.ApiMessageService;
import dk.digitalidentity.medcommailbox.service.S3Service;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.multipart.MultipartFile;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class MessageApiControllerConcurrencyTest {
	// MariaDB som i drift, og i en anden tidszone end JVM'en som en Docker-base i UTC
	private static final GenericContainer<?> DB = new GenericContainer<>("mariadb:10.6.14")
			.withEnv("MARIADB_ROOT_PASSWORD", "test")
			.withEnv("MARIADB_DATABASE", "test")
			.withCommand("--default-time-zone=-10:00")
			.withExposedPorts(3306)
			.waitingFor(Wait.forLogMessage(".*ready for connections.*", 2));

	@DynamicPropertySource
	static void database(final DynamicPropertyRegistry registry) {
		DB.start();
		registry.add("spring.datasource.url", () -> "jdbc:mariadb://" + DB.getHost() + ":" + DB.getMappedPort(3306) + "/test");
		registry.add("spring.datasource.username", () -> "root");
		registry.add("spring.datasource.password", () -> "test");
	}

	@Autowired
	private MessageApiController controller;
	@Autowired
	private ApiMessageService apiMessageService;
	@Autowired
	private ApiMessageDao apiMessageDao;
	@MockitoBean
	private S3Service s3Service;

	@Test
	void simultaneousUploadsKeepEveryFileWhenOneFails() throws Exception {
		final String groupId = UUID.randomUUID().toString();
		final Map<String, byte[]> s3 = new ConcurrentHashMap<>();
		final AtomicReference<String> failedFile = new AtomicReference<>();
		when(s3Service.downloadBytes(anyString())).thenAnswer(invocation -> s3.get(invocation.<String>getArgument(0)));
		when(s3Service.upload(anyString(), anyString(), any())).thenAnswer(invocation -> {
			final byte[] zip = invocation.getArgument(2);
			if (failedFile.compareAndSet(null, names(zip).getFirst())) {
				// De andre uploads når at stille sig i kø, før den første ruller tilbage
				Thread.sleep(300);
				throw new IllegalStateException("S3 er nede");
			}
			final String key = invocation.getArgument(0) + "/" + invocation.getArgument(1);
			Thread.sleep(100);
			s3.put(key, zip);
			return key;
		});

		final List<String> fileNames = IntStream.rangeClosed(1, 4).mapToObj(i -> "bilag" + i + ".pdf").toList();
		final CountDownLatch start = new CountDownLatch(1);
		final ExecutorService executor = Executors.newFixedThreadPool(fileNames.size());
		final List<Throwable> failures = new ArrayList<>();
		try {
			final List<Future<?>> uploads = fileNames.stream()
					.<Future<?>>map(fileName -> executor.submit(() -> {
						start.await();
						return upload(groupId, fileName);
					}))
					.toList();
			start.countDown();
			for (final Future<?> upload : uploads) {
				try {
					upload.get(30, TimeUnit.SECONDS);
				} catch (ExecutionException e) {
					failures.add(e.getCause());
				}
			}
		} finally {
			executor.shutdownNow();
		}

		assertThat(failures).singleElement().extracting(Throwable::getMessage).isEqualTo("S3 er nede");
		assertThat(s3).hasSize(1);
		assertThat(names(s3.values().iterator().next()))
				.containsExactlyInAnyOrderElementsOf(fileNames.stream().filter(f -> !f.equals(failedFile.get())).toList());
	}

	@Test
	void newGroupSurvivesCleanup() {
		final String groupId = UUID.randomUUID().toString();
		when(s3Service.upload(anyString(), anyString(), any())).thenReturn("nøgle");

		upload(groupId, "bilag.pdf");
		apiMessageService.deleteExpiredMessaged();

		assertThat(apiMessageDao.findAll()).extracting(ApiMessage::getGroupId).contains(groupId);
	}

	private Object upload(final String groupId, final String fileName) {
		final MultipartFile file = new MockMultipartFile("files", fileName, "application/pdf", "%PDF".getBytes());
		return controller.createAttachment(new MultipartFile[] { file }, groupId);
	}

	private static List<String> names(final byte[] zip) {
		final List<String> names = new ArrayList<>();
		try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
			ZipEntry entry;
			while ((entry = zis.getNextEntry()) != null) {
				names.add(entry.getName());
			}
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		return names;
	}
}
