package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.model.entity.Binary;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MedcomSenderAttachmentDataTest {

	@Test
	@DisplayName("3.3.8.2: et tidligere bilag hentes under den nøgle filen blev gemt med, ikke en vi selv bygger")
	void historicalAttachmentDataIsReadFromTheStoredKey() throws Exception {
		Mail source = new Mail();
		Reference file = new Reference();
		file.setObjectIdentifier("0a1b2c3d4e5f60718293a4b5c6d7e8f9");
		file.setObjectExtensionCode("pdf");
		MailThreadService thread = mock(MailThreadService.class);
		when(thread.filesInThread(source)).thenReturn(Map.of("urn:uuid:bilag", file));

		Binary binary = new Binary();
		binary.setS3FileKey("bin/Bilag.pdf.encrypted");
		BinaryService binaries = mock(BinaryService.class);
		when(binaries.findByIdentifier(file.getObjectIdentifier())).thenReturn(Optional.of(binary));
		S3Service s3 = mock(S3Service.class);
		when(s3.downloadBytes("bin/Bilag.pdf.encrypted")).thenReturn(new byte[] { 1 });

		MedcomSenderService sender = new MedcomSenderService(null, null, null, s3, null, null, null, null, thread, binaries);
		Map<String, byte[]> data = ReflectionTestUtils.invokeMethod(sender, "loadThreadAttachmentData", source);

		assertThat(data).containsOnlyKeys("urn:uuid:bilag");
	}
}
