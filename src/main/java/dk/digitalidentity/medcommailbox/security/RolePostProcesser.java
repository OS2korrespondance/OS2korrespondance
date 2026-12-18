package dk.digitalidentity.medcommailbox.security;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.RoleConstants;
import dk.digitalidentity.medcommailbox.model.entity.enums.AuditLogOperation;
import dk.digitalidentity.medcommailbox.service.AuditLogService;
import dk.digitalidentity.samlmodule.model.SamlGrantedAuthority;
import dk.digitalidentity.samlmodule.model.SamlLoginPostProcessor;
import dk.digitalidentity.samlmodule.model.TokenUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
public class RolePostProcesser implements SamlLoginPostProcessor {

	@Autowired
	private AuditLogService auditLogService;

	@Autowired
	private MedcomMailboxConfiguration config;

	@Override
	public void process(TokenUser tokenUser) {
		final String adminRole = "ROLE_" + config.getAdminRoleId();
		final String userRole = "ROLE_" + config.getUserRoleId();
		final String sendOnlyRole = "ROLE_" + config.getSendOnlyRoleId();

		boolean isAdmin = false;
		// one authority per role assignment, each with its own location constraint
		final List<SamlGrantedAuthority> userAuthorities = new ArrayList<>();
		final List<SamlGrantedAuthority> sendOnlyAuthorities = new ArrayList<>();

		for (SamlGrantedAuthority grantedAuthority : tokenUser.getAuthorities()) {
			if (adminRole.equals(grantedAuthority.getAuthority())) {
				isAdmin = true;
			} else if (userRole.equals(grantedAuthority.getAuthority())) {
				userAuthorities.add(new SamlGrantedAuthority(RoleConstants.USER, grantedAuthority.getConstraints()));
			} else if (sendOnlyRole.equals(grantedAuthority.getAuthority())) {
				sendOnlyAuthorities.add(new SamlGrantedAuthority(RoleConstants.SEND_ONLY, grantedAuthority.getConstraints()));
			}
			//Test data
			//List.of(new Constraint("http://os2korrespondance.dk/constraints/lokationsnummer/1", "5790001382432,2220001382432,5790000120400,5790000121441"))
		}

		List<SamlGrantedAuthority> newAuthorities = new ArrayList<>();

		if (isAdmin) {
			newAuthorities.add(new SamlGrantedAuthority(RoleConstants.ADMIN));
		}

		// USER takes precedence over SEND_ONLY when both are present
		newAuthorities.addAll(userAuthorities.isEmpty() ? sendOnlyAuthorities : userAuthorities);

		if (newAuthorities.isEmpty()) {
			throw new InsufficientAuthenticationException("Ingen roller til systemet - adgang nægtet");
		}

		tokenUser.setAuthorities(newAuthorities);

		auditLogService.log(AuditLogOperation.USER_LOGGED_IN, null, tokenUser.getUsername());
	}
}
