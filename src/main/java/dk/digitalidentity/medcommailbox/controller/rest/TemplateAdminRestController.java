package dk.digitalidentity.medcommailbox.controller.rest;

import dk.digitalidentity.medcommailbox.security.RequireAdminAccess;
import dk.digitalidentity.medcommailbox.service.MessageTemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RequireAdminAccess
@RestController
@RequiredArgsConstructor
public class TemplateAdminRestController {

	private final MessageTemplateService messageTemplateService;

	@PostMapping("/rest/admin/templates/{id}/delete")
	public ResponseEntity<Void> delete(@PathVariable long id) {
		return messageTemplateService.delete(id) ? ResponseEntity.ok().build() : ResponseEntity.notFound().build();
	}
}
