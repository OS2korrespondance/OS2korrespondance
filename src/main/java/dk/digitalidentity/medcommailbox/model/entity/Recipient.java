package dk.digitalidentity.medcommailbox.model.entity;

import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.util.YdernummerUtil;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "recipient")
public class Recipient {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private long id;
	
	@Column
	private String eanIdentifier;
	
	@Column
	private String identifier;
	
	@Enumerated(EnumType.STRING)
	@Column
	private IdentifierCode identifierCode;
	
	@Column(length = 35)
	private String shortOrganisationName;

	@Column
	private String fullOrganisationName;

	@Column
	private String departmentName;

	@Column
	private String unitName;

	@Column
	private String streetName;

	@Column
	private String districtName;

	@Column
	private String postcodeIdentifier;

	@Column
	private String phoneNumber;

	@Column
	private String sorCode;

	@Column
	private String entityType;

	@Column
	private String institutionName;

	@Column
	private String regionId;

	// Ukendt for modtagere uden for SOR, og så er bilag tilladt som før.
	@Column
	private boolean canReceiveAttachments = true;

	@Column
	private boolean active;

	@Column
	private LocalDateTime sorUpdated;

	@Column(columnDefinition = "TEXT")
	private String searchText;

	public boolean isFromSor() {
		return sorUpdated != null;
	}

	public boolean attachmentsBlocked() {
		return active && !canReceiveAttachments;
	}

	// Rækker oprettet før SOR-importen har SOR-koden i identifier, men et ydernummer er aldrig en SOR-kode.
	public String getSorIdentifier() {
		if (sorCode != null) {
			return sorCode;
		}
		return identifierCode == IdentifierCode.ydernummer ? null : identifier;
	}

	/**
	 * Ensrettter ydernummeret til kanonisk 6-cifret form uanset hvilken skrive-sti
	 * modtageren gemmes via (admin-oprettelse, indgående beskeder m.m.), så det
	 * matcher ydernumre fra SF0830/CPR-opslag ved opslag. Andre identifikationstyper
	 * røres ikke.
	 */
	@PrePersist
	@PreUpdate
	void normalizeYdernummer() {
		if (identifierCode == IdentifierCode.ydernummer) {
			identifier = YdernummerUtil.normalize(identifier);
		}
	}
}
