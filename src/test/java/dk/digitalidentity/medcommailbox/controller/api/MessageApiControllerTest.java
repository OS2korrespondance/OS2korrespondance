package dk.digitalidentity.medcommailbox.controller.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dk.digitalidentity.medcommailbox.model.entity.ApiMessage;
import dk.digitalidentity.medcommailbox.service.ApiMessageService;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@ExtendWith(MockitoExtension.class)
class MessageApiControllerTest {

	private static final String GROUP_ID = "de305d54-75b4-431b-adb2-eb6b9e546014";

	@Mock
	private ApiMessageService apiMessageService;

	@Spy
	private TransactionTemplate transactionTemplate = new TransactionTemplate(mock(PlatformTransactionManager.class));

	@InjectMocks
	private MessageApiController controller;

	@Test
	void createAttachment_replacesFileWithSameNameInExistingGroup() throws IOException {
		ApiMessage existing = new ApiMessage();
		existing.setFileName("svar.pdf");
		when(apiMessageService.lockGroup(anyLong())).thenReturn(existing);
		when(apiMessageService.getExisting(GROUP_ID)).thenReturn(zip(Map.of("svar.pdf", "gammel")));

		MultipartFile upload = new MockMultipartFile("files", "svar.pdf", "application/pdf", "ny".getBytes());
		controller.createAttachment(new MultipartFile[] { upload }, GROUP_ID);

		ArgumentCaptor<byte[]> zipBytes = ArgumentCaptor.forClass(byte[].class);
		verify(apiMessageService).updateApiMessage(any(), anyString(), anyLong(), zipBytes.capture());
		assertThat(unzip(zipBytes.getValue())).containsExactly(Map.entry("svar.pdf", "ny"));
	}

	private static byte[] zip(Map<String, String> entries) throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		try (ZipOutputStream zos = new ZipOutputStream(baos)) {
			for (Map.Entry<String, String> entry : entries.entrySet()) {
				zos.putNextEntry(new ZipEntry(entry.getKey()));
				zos.write(entry.getValue().getBytes());
				zos.closeEntry();
			}
		}
		return baos.toByteArray();
	}

	private static Map<String, String> unzip(byte[] zipBytes) throws IOException {
		Map<String, String> entries = new LinkedHashMap<>();
		try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
			ZipEntry entry;
			while ((entry = zis.getNextEntry()) != null) {
				entries.put(entry.getName(), new String(zis.readAllBytes()));
			}
		}
		return entries;
	}
}
