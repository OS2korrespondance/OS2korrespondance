package dk.digitalidentity.medcommailbox.controller.rest;

import dk.digitalidentity.medcommailbox.model.entity.UserProfile;
import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import dk.digitalidentity.medcommailbox.security.RequireSendAccess;
import dk.digitalidentity.medcommailbox.security.SecurityUtil;
import dk.digitalidentity.medcommailbox.service.UserProfileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RequireSendAccess
@RestController
@Slf4j
public class ProfileRestController {

	@Autowired
	private SecurityUtil securityUtil;

	@Autowired
	private UserProfileService userProfileService;

	record ProfileDTO(String signature, String authorName, String authorRole, String authorRoleText, String authorPhone) {}

	@PostMapping("/rest/profile/save")
	public ResponseEntity<?> saveProfile(@RequestBody ProfileDTO dto) {
		String userId = securityUtil.getUserId();
		if (userId == null) {
			return ResponseEntity.status(401).build();
		}

		UserProfile profile = userProfileService.getByUserId(userId)
				.orElseGet(() -> {
					UserProfile p = new UserProfile();
					p.setUserId(userId);
					return p;
				});

		profile.setSignature(dto.signature() != null ? dto.signature() : "");
		profile.setAuthorName(dto.authorName());
		profile.setAuthorPhone(dto.authorPhone());
		profile.setAuthorRoleText(dto.authorRoleText());

		if (dto.authorRole() != null && !dto.authorRole().isEmpty()) {
			profile.setAuthorRole(PractitionerRoleCode.valueOf(dto.authorRole()));
		} else {
			profile.setAuthorRole(null);
		}

		userProfileService.save(profile);
		return ResponseEntity.ok().build();
	}
}
