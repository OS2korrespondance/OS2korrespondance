package dk.digitalidentity.medcommailbox.controller.mvc;

import dk.digitalidentity.medcommailbox.security.SecurityUtil;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
public class SendOnlyModelAdvice {

	@ModelAttribute("sendOnlyUser")
	public boolean isSendOnlyUser() {
		return SecurityUtil.isSendOnlyUser();
	}
}
