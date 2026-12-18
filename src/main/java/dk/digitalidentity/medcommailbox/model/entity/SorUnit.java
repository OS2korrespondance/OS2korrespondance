package dk.digitalidentity.medcommailbox.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** En SOR-enhed der bruger et lokationsnummer, eget eller arvet. */
@Getter
@Setter
@Entity
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "sor_unit")
public class SorUnit {

	@Id
	private String sorId;

	@Column
	private String sorType;

	@Column
	private String name;

	@Column
	private String entityType;

	@Column
	private String ydernummer;

	@Column
	private String eanLocationCode;
}
