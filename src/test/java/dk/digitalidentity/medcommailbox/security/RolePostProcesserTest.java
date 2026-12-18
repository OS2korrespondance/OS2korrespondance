package dk.digitalidentity.medcommailbox.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.RoleConstants;
import dk.digitalidentity.medcommailbox.service.AuditLogService;
import dk.digitalidentity.samlmodule.model.SamlGrantedAuthority;
import dk.digitalidentity.samlmodule.model.SamlGrantedAuthority.Constraint;
import dk.digitalidentity.samlmodule.model.TokenUser;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RolePostProcesserTest {

	private static final String LOCATION = "http://os2korrespondance.dk/constraints/lokationsnummer/1";

	@Mock
	private AuditLogService auditLogService;

	@Spy
	private MedcomMailboxConfiguration config = new MedcomMailboxConfiguration();

	@InjectMocks
	private RolePostProcesser processor;

	@Test
	void process_keepsEveryUserRoleAssignmentAndDropsSendOnly() {
		config.setUserRoleId("user");
		config.setSendOnlyRoleId("sendOnly");
		final TokenUser tokenUser = TokenUser.builder()
				.authorities(List.of(
						new SamlGrantedAuthority("ROLE_user", List.of(new Constraint(LOCATION, "1111111111111"))),
						new SamlGrantedAuthority("ROLE_user", List.of(new Constraint(LOCATION, "2222222222222"))),
						new SamlGrantedAuthority("ROLE_sendOnly", List.of(new Constraint(LOCATION, "3333333333333")))))
				.build();

		processor.process(tokenUser);

		assertThat(tokenUser.getAuthorities())
				.extracting(SamlGrantedAuthority::getAuthority, a -> a.getConstraints().getFirst().getConstraintValue())
				.containsExactlyInAnyOrder(
						tuple(RoleConstants.USER, "1111111111111"),
						tuple(RoleConstants.USER, "2222222222222"));
	}
}
