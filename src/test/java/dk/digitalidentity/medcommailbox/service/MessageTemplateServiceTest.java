package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.dao.MessageTemplateDao;
import dk.digitalidentity.medcommailbox.model.entity.MessageTemplate;
import dk.digitalidentity.medcommailbox.model.entity.enums.AuditLogOperation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessageTemplateServiceTest {

	@Mock
	private MessageTemplateDao messageTemplateDao;
	@Mock
	private AuditLogService auditLogService;
	@InjectMocks
	private MessageTemplateService service;

	@Test
	void deletionIsWrittenToTheAuditLog() {
		MessageTemplate template = MessageTemplate.builder().id(7).templateName("Indkaldelse").build();
		when(messageTemplateDao.findById(7L)).thenReturn(Optional.of(template));

		assertThat(service.delete(7)).isTrue();

		verify(messageTemplateDao).delete(template);
		verify(auditLogService).log(AuditLogOperation.TEMPLATE_DELETED, "Skabelon: Indkaldelse");
	}
}
