package dk.digitalidentity.medcommailbox.model.entity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import dk.digitalidentity.medcommailbox.model.entity.enums.CareCommunicationCategory;
import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import jakarta.persistence.CascadeType;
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
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.MedicalSpecialityCodeType;
import dk.digitalidentity.medcommailbox.model.entity.enums.Status;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "mail")
public class Mail {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private long id;
	
	@Column
	private String subject;

	/** Ny, svar eller videresendt — protokollens trin 3.1.1.2, 3.1.2.2 og 3.1.3.2 kræver at det ses. */
	@Column
	@Enumerated(EnumType.STRING)
	private dk.digitalidentity.medcommailbox.model.entity.enums.MessageKind messageKind;
	
	@Column
	private String content;
	
	@Column
	@Enumerated(EnumType.STRING)
	private Folder folder;
	
	@Column
	@Enumerated(EnumType.STRING)
	private Status status;
	
	@Column
	private LocalDateTime sent;
	
	@Column
	private LocalDateTime received;
	
	@OneToMany(mappedBy = "mail", cascade = CascadeType.ALL, fetch = FetchType.LAZY, orphanRemoval = true)
	private List<Reference> references = new ArrayList<>();
	
	@Column(name = "read_mail")
	private boolean read;
	
	@Column
	private boolean draft;
	
	@Column
	private LocalDateTime created;
	
	@Column(name = "s3_file_key")
	private String s3FileKey;
	
	@Column(name = "high_priority_mail")
	private boolean highPriority;
	
	@Column
	private String envelopeIdentifier;
	
	@Column
	private String letterIdentifier;
	
	@Column
	private boolean receivedNegativeReceipt;
	
	@Column
	private String negativeReceiptReason;
	
	@Column
	private String senderDepartmentName;
	
	@Column
	@Enumerated(EnumType.STRING)
	private MedicalSpecialityCodeType senderMedicalSpecialityCode;

	@Column
	private LocalDate deletedDate;

	@Column
	@Enumerated(EnumType.STRING)
	private Folder originalFolder;

	@Column
	private String associatedIdentifier;

	@Column
	private String caseId;

	// the six settings bellow are for FHIR careCommunication
	@Column(name = "category")
	@Enumerated(EnumType.STRING)
	private CareCommunicationCategory category;

	@Column(name = "author_name")
	private String authorName;

	@Column(name = "author_role")
	@Enumerated(EnumType.STRING)
	private PractitionerRoleCode authorRole;

	// if authorRole does not match any PractitionerRoleCode
	@Column(name = "author_role_text")
	private String authorRoleText;

	@Column(name = "author_phone")
	private String authorPhone;

	@Column(name = "conversation_id")
	private String conversationId;

	/** Communication.extension:sender, fx et team hos afsenderen, som det vises for brugeren. */
	@Column(name = "specific_sender")
	private String specificSender;

	/** Communication.recipient, som det vises for brugeren. */
	@Column(name = "specific_recipient")
	private String specificRecipient;

	@OneToOne(cascade = CascadeType.ALL)
	@JoinColumn(name = "binary_id", referencedColumnName = "id")
	private BinaryMessage binaryMessage;

	@ManyToOne(fetch = FetchType.LAZY, cascade = {CascadeType.MERGE, CascadeType.PERSIST})
	@JoinColumn(name = "patient_id")
	private Patient patient;
	
	@ManyToOne(fetch = FetchType.LAZY, cascade = {CascadeType.MERGE, CascadeType.PERSIST})
	@JoinColumn(name = "sender_id")
	private Recipient sender;
	
	@ManyToOne(fetch = FetchType.LAZY, cascade = {CascadeType.MERGE, CascadeType.PERSIST})
	@JoinColumn(name = "recipient_id")
	private Recipient recipient;
	
	@ManyToOne(fetch = FetchType.LAZY, cascade = {CascadeType.MERGE, CascadeType.PERSIST})
	@JoinColumn(name = "answer_to")
	private Mail answerTo;

	@ManyToOne(fetch = FetchType.LAZY, cascade = {CascadeType.MERGE, CascadeType.PERSIST})
	@JoinColumn(name = "forwarded_from")
	private Mail forwardedFrom;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "inbox_folder_id")
	private InboxFolder inboxFolder;

	@OneToMany(mappedBy = "mail", cascade = CascadeType.ALL, fetch = FetchType.LAZY, orphanRemoval = true)
	@OrderBy("sortOrder ASC")
	private List<MailPayload> payloads = new ArrayList<>();

	/**
	 * Returns the display-friendly author role text.
	 * Prefers the enum display name if available, falls back to free-text.
	 */
	public String getAuthorRoleDisplayName() {
		if (authorRole != null) {
			return authorRole.getDisplayName();
		}
		return authorRoleText;
	}

	/**
	 * Returns true if this message was sent/received using the FHIR CareCommunication format.
	 * Can be used in templates to distinguish between XDIS91 and FHIR messages.
	 */
	public boolean isFhirMessage() {
		return category != null;
	}

	/**
	 * used in UI
	 * True if this mail has more than one payload (i.e. it was received as part of a thread).
	 * Single-payload FHIR messages and all OIOXML messages return false.
	 */
	public boolean hasPayloadHistory() {
		if (payloads == null) {
			return false;
		}
		long textPayloadCount = payloads.stream()
				.filter(p -> !p.isAttachment())
				.count();
		return textPayloadCount > 1;
	}

	/**
	 * Er afsnittet det der vises som beskedens egen tekst? Sammenligningen er på id og ikke på
	 * instans, fordi trådvisningen henter afsnittene ad en anden vej end beskedens egen liste.
	 */
	public boolean isOwnLatestText(MailPayload payload) {
		int index = getLatestTextPayloadIndex();
		if (index < 0 || payload == null) {
			return false;
		}
		MailPayload own = payloads.get(index);
		if (payload == own) {
			return true;
		}
		if (own.getId() != 0 && own.getId() == payload.getId()) {
			return true;
		}
		// Sidste udvej når afsnittet er hentet ad en anden vej end beskedens egen liste.
		return own.getIdentifier() != null && own.getIdentifier().equals(payload.getIdentifier())
				&& payload.getMail() == this;
	}

	/** Afsnittet der vises som beskedens egen tekst; det skal ikke gentages i trådhistorikken. */
	public int getLatestTextPayloadIndex() {
		if (payloads == null) {
			return -1;
		}
		for (int i = payloads.size() - 1; i >= 0; i--) {
			if (!payloads.get(i).isAttachment()) {
				return i;
			}
		}
		return -1;
	}
}
