package dk.digitalidentity.medcommailbox.config;

import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class Sender {
	private String eanIdentifier;
	private String identifier;
	private IdentifierCode identifierCode;
	private String organisationName;
	private String sorIdentifier;

	/**
	 * FHIR kræver en SOR-kode; XDIS91 tager {@link #identifier}, der lige så godt kan være et
	 * kommunenummer. Er SOR-koden ikke sat, bruges den gamle værdi, og profilvalideringen afviser
	 * beskeden hvis den ikke duer som SOR-kode.
	 */
	public String getSorIdentifier() {
		return sorIdentifier != null && !sorIdentifier.isBlank() ? sorIdentifier : identifier;
	}
}
