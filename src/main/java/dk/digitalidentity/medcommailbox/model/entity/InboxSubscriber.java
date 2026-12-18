package dk.digitalidentity.medcommailbox.model.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "inbox_subscriber")
public class InboxSubscriber {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private long id;

	@Column
	private String email;

	@Column(name = "notify_new_message", nullable = false)
	private boolean notifyNewMessage = true;

	@Column(name = "notify_negative_receipt", nullable = false)
	private boolean notifyNegativeReceipt = true;

	@ManyToOne(fetch = FetchType.LAZY, cascade = { CascadeType.MERGE, CascadeType.PERSIST})
	@JoinColumn(name = "inbox_id")
	private Inbox inbox;

}
