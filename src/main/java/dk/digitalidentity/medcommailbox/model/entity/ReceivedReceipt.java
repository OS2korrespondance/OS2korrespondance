package dk.digitalidentity.medcommailbox.model.entity;

import java.time.LocalDateTime;

import dk.digitalidentity.medcommailbox.model.entity.enums.ReceiptType;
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

/** En kvittering modtaget på en afsendt besked; loggen selv bærer kun den seneste. */
@Getter
@Setter
@Entity
@Table(name = "received_receipt")
public class ReceivedReceipt {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "receipt_log_id")
	private MedcomLog log;

	@Column
	private LocalDateTime receivedTts;

	@Column
	@Enumerated(EnumType.STRING)
	private ReceiptType receiptType;

	@Column
	private String negativeReceiptReason;

	@Column(name = "receipt_s3_file_key")
	private String receiptS3FileKey;

	@Column
	private String receiptXml;
}
