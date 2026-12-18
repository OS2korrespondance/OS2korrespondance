package dk.digitalidentity.medcommailbox.model.entity;

import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "user_profiles")
@Getter
@Setter
public class UserProfile {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private long id;

	@Column(nullable = false, unique = true)
	private String userId;

	@Column(columnDefinition = "TEXT")
	private String signature;

	// ── FHIR author defaults ────────────────────────────────────────────

	@Column(name = "author_name")
	private String authorName;

	@Column(name = "author_role")
	@Enumerated(EnumType.STRING)
	private PractitionerRoleCode authorRole;

	@Column(name = "author_role_text")
	private String authorRoleText;

	@Column(name = "author_phone")
	private String authorPhone;
}
