package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.S3;
import dk.digitalidentity.medcommailbox.dao.MedcomLogDao;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * En besked med bilag sprænger MariaDBs max_allowed_packet midt i insertet, og beskeden er
 * afleveret inden da — så rollbacken efterlader den som udkast.
 */
class MedcomLogMessageTest {

	@Test
	@DisplayName("Den store besked lægges i S3 og kan læses tilbage; den lille bliver i rækken")
	void largeMessagesGoToS3() throws Exception {
		String stor = "<Bundle>" + "x".repeat(2 * 1024 * 1024) + "</Bundle>";
		S3Service s3 = mock(S3Service.class);
		when(s3.upload(anyString(), anyString(), any())).thenReturn("bilag/besked.xml");
		when(s3.downloadBytes("bilag/besked.xml")).thenReturn(stor.getBytes(StandardCharsets.UTF_8));
		MedcomLogService service = serviceWith(s3);

		MedcomLog log = new MedcomLog();
		service.setMessage(log, stor);

		assertThat(log.getMailXml()).isNull();
		assertThat(log.getMailS3FileKey()).isEqualTo("bilag/besked.xml");
		assertThat(service.messageOf(log)).isEqualTo(stor);

		MedcomLog lille = new MedcomLog();
		service.setMessage(lille, "<Bundle/>");
		assertThat(lille.getMailS3FileKey()).isNull();
		assertThat(service.messageOf(lille)).isEqualTo("<Bundle/>");
	}

	@Test
	@DisplayName("Oprydningen sletter også en gammel logs besked i S3")
	void deletingOldLogsAlsoDeletesTheirMessageInS3() {
		S3Service s3 = mock(S3Service.class);
		MedcomLogDao dao = mock(MedcomLogDao.class);
		MedcomLog stor = new MedcomLog();
		stor.setMailS3FileKey("bilag/besked.xml");
		List<MedcomLog> gamle = List.of(stor, new MedcomLog());
		when(dao.findByMailTtsBeforeOrReceiptTtsBefore(any(), any())).thenReturn(gamle);
		MedcomLogService service = serviceWith(s3);
		ReflectionTestUtils.setField(service, "logDao", dao);

		service.deleteOldLogs("13M");

		verify(s3).delete("bilag/besked.xml");
		verifyNoMoreInteractions(s3);
		verify(dao).deleteAll(gamle);
	}

	private static MedcomLogService serviceWith(S3Service s3) {
		MedcomMailboxConfiguration configuration = new MedcomMailboxConfiguration();
		S3 s3Config = new S3();
		s3Config.setBinDirectory("bilag");
		configuration.setS3(s3Config);

		MedcomLogService service = new MedcomLogService();
		ReflectionTestUtils.setField(service, "s3Service", s3);
		ReflectionTestUtils.setField(service, "configuration", configuration);
		return service;
	}
}
