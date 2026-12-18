package dk.digitalidentity.medcommailbox.datatables.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.Immutable;

import java.time.LocalDateTime;

@Entity
@Getter
@Immutable
@Table(name = "recipient")
public class RecipientDatatable {

	@Id
	private long id;

	@Column
	private String fullOrganisationName;

	@Column
	private String entityType;

	@Column
	private String eanIdentifier;

	@Column
	private String sorCode;

	@Column
	private String streetName;

	@Column
	private String postcodeIdentifier;

	@Column
	private String districtName;

	@Column
	private boolean canReceiveAttachments;

	@Column
	private boolean active;

	@Column
	private LocalDateTime sorUpdated;
}
