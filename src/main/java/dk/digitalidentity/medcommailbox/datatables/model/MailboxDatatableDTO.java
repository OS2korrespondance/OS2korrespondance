package dk.digitalidentity.medcommailbox.datatables.model;

import jakarta.persistence.Column;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import dk.digitalidentity.medcommailbox.model.entity.enums.CareCommunicationCategory;
import dk.digitalidentity.medcommailbox.util.PatientIdentifier;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Getter
@Setter
@Table(name = "view_mailbox")
public class MailboxDatatableDTO {
	@Id
	@Column
	private long id;


	@Column
	private boolean highPriorityMail;

	@Column
	private String originalFolder;

	@Column
	private String associatedIdentifier;

	@Column
	private String subject;

	@Column
	private int attachmentCount;

	@Column
	private LocalDateTime received;

	@Column
	private String otherParty;

	@Column
	private String folder;

	@Column
	private boolean receivedNegativeReceipt;

	@Column
	private Long inboxFolderId;

	@Column(name="read_mail")
	private boolean isRead;

	@Column
	private String patientCpr;

	@Column
	private boolean patientAlternativeIdentifier;

	@Column
	private String patientName;

	@Column
	private boolean replied;

	@Column
	@Enumerated(EnumType.STRING)
	private dk.digitalidentity.medcommailbox.model.entity.enums.MessageKind messageKind;

	@Column
	@Enumerated(EnumType.STRING)
	private CareCommunicationCategory category;

	public String getCategoryName() {
		return category != null ? category.getDisplayName() : null;
	}

	/** Kolonnen hedder CPR, så kun et erstatningsnummer skal have sin kvalifikator med. */
	public String getPatientCprDisplay() {
		if (patientCpr == null) {
			return "";
		}
		return patientAlternativeIdentifier
				? PatientIdentifier.display(patientCpr, true)
				: PatientIdentifier.formatted(patientCpr, false);
	}
}
