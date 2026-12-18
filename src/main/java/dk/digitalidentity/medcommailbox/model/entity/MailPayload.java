package dk.digitalidentity.medcommailbox.model.entity;

import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "mail_payload")
public class MailPayload {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private long id;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "mail_id")
	private Mail mail;

	@Column(name = "sort_order")
	private int sortOrder;

	@Column(name = "sent_at")
	private LocalDateTime sentAt;

	@Column(name = "content", columnDefinition = "TEXT")
	private String content;

	@Column(name = "attachment_title")
	private String attachmentTitle;

	/** MedComs egen identifikator på afsnittet; nøglen til at vise det én gang når flere beskeder bærer det. */
	@Column
	private String identifier;

	/** Bilag uden data er en henvisning til en fil modtageren allerede har fra en tidligere besked. */
	@Column
	private boolean attachmentIncluded;

	@Column(name = "author_name")
	private String authorName;

	@Column(name = "author_role")
	@Enumerated(EnumType.STRING)
	private PractitionerRoleCode authorRole;

	@Column(name = "author_role_text")
	private String authorRoleText;

	@Column(name = "author_phone")
	private String authorPhone;

	/** Afsnittets egen afsenderorganisation, læst af den Provenance der navngiver afsnittet. */
	@Column(name = "author_organisation")
	private String authorOrganisation;

	/** Afsenderens oprettelsestidspunkt for bilaget, ikke tidspunktet det blev vedhæftet. */
	@Column(name = "attachment_created")
	private LocalDateTime attachmentCreated;

	/** Sat når bilaget er et link frem for en fil. */
	@Column(name = "attachment_url")
	private String attachmentUrl;

	public boolean isAttachment() {
		return attachmentTitle != null;
	}

	/**
	 * Display-friendly author role: enum display name if available, otherwise free-text.
	 */
	public String getAuthorRoleDisplayName() {
		if (authorRole != null) {
			return authorRole.getDisplayName();
		}
		return authorRoleText;
	}
}
