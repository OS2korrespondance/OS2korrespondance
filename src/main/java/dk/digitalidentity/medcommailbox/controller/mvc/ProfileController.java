package dk.digitalidentity.medcommailbox.controller.mvc;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.model.entity.UserProfile;
import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import dk.digitalidentity.medcommailbox.security.RequireSendAccess;
import dk.digitalidentity.medcommailbox.security.SecurityUtil;
import dk.digitalidentity.medcommailbox.service.UserProfileService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.Optional;

@RequireSendAccess
@Controller
public class ProfileController {

	@Autowired
	private SecurityUtil securityUtil;

	@Autowired
	private UserProfileService userProfileService;

	@Autowired
	private MedcomMailboxConfiguration configuration;

	@GetMapping("/profile")
	public String getProfile(Model model) {
		String userId = securityUtil.getUserId();
		Optional<UserProfile> profileOpt = userProfileService.getByUserId(userId);

		model.addAttribute("signature", profileOpt.map(UserProfile::getSignature).orElse(""));
		model.addAttribute("fhirEnabled", configuration.isFhirEnabled());

		if (configuration.isFhirEnabled()) {
			model.addAttribute("practitionerRoles", PractitionerRoleCode.selectable());
			model.addAttribute("authorName", profileOpt.map(UserProfile::getAuthorName).orElse(""));
			model.addAttribute("authorRole", profileOpt.map(UserProfile::getAuthorRole).orElse(null));
			model.addAttribute("authorRoleText", profileOpt.map(UserProfile::getAuthorRoleText).orElse(""));
			model.addAttribute("authorPhone", profileOpt.map(UserProfile::getAuthorPhone).orElse(""));
		}

		model.addAttribute("page", "profile");
		return "profile";
	}
}
