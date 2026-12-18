package dk.digitalidentity.medcommailbox.controller.mvc;

import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.security.RequireSendAccess;
import dk.digitalidentity.medcommailbox.service.MailService;
import dk.digitalidentity.medcommailbox.session.UserSession;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Objects;

@RequireSendAccess
@Controller
@RequiredArgsConstructor
public class ReceiptController {

	private final MailService mailService;
	private final UserSession userSession;

	private record MailDTO(String recipient, String sender, String subject, LocalDateTime sentDate) {}

	@GetMapping("/receipt/{id}")
	public String receipt(Model model, @PathVariable long id) {
		// Only the message the user just sent may be shown
		if (!Objects.equals(userSession.getLastSentMailId(), id)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		}
		Mail mail = mailService.getById(id);

		if (mail == null) {
			return "redirect:/receipt";
		}

		MailDTO dto = new MailDTO(
				mail.getRecipient() != null ? mail.getRecipient().getFullOrganisationName() : "Ukendt modtager",
				afsender(mail),
				StringUtils.hasText(mail.getSubject()) ? mail.getSubject()                   : "Ingen emne",
				mail.getSent()      != null ? mail.getSent()                                 : null
		);

		model.addAttribute("message", dto);
		return "receipt";
	}

	/** En ny besked har ingen afsenderorganisation gemt; postkassen er vores egen og står i konfigurationen. */
	private String afsender(Mail mail) {
		if (mail.getSender() != null && StringUtils.hasText(mail.getSender().getFullOrganisationName())) {
			return mail.getSender().getFullOrganisationName();
		}
		return mailService.getSenderName(mail.getAssociatedIdentifier()).orElse("Ukendt afsender");
	}

	@GetMapping("/receipt")
	public String receipt(Model model) {
		model.addAttribute("message", null);
		return "receipt";
	}

}
