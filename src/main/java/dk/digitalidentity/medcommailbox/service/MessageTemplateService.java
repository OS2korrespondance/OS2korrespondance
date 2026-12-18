package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.dao.MessageTemplateDao;
import dk.digitalidentity.medcommailbox.model.entity.MessageTemplate;
import dk.digitalidentity.medcommailbox.model.entity.enums.AuditLogOperation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Slf4j
@Service
public class MessageTemplateService {

	@Autowired
	private MessageTemplateDao messageTemplateDao;
	@Autowired
	private AuditLogService auditLogService;

	public void save (MessageTemplate messageTemplate) {
		messageTemplateDao.save(messageTemplate);
	}

	public Optional<MessageTemplate> get(long id) {
		return messageTemplateDao.findById(id);
	}

	public List<MessageTemplate> getAllSortedByName () {
		return messageTemplateDao.findAll(Sort.by(Sort.Order.desc("templateName")));
	}

	public List<MessageTemplate> getAllForAdministration() {
		return messageTemplateDao.findAll(Sort.by("templateName"));
	}

	@Transactional
	public boolean delete(long id) {
		Optional<MessageTemplate> template = messageTemplateDao.findById(id);
		if (template.isEmpty()) {
			return false;
		}

		messageTemplateDao.delete(template.get());
		auditLogService.log(AuditLogOperation.TEMPLATE_DELETED, "Skabelon: " + template.get().getTemplateName());
		return true;
	}
}
