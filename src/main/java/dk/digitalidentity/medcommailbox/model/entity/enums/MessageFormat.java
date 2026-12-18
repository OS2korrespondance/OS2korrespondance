package dk.digitalidentity.medcommailbox.model.entity.enums;

import lombok.Getter;

@Getter
public enum MessageFormat {
	OIOXML("OIOXML"),
	FHIR("FHIR");

	private final String displayValue;

	MessageFormat(String displayValue) {
		this.displayValue = displayValue;
	}
}
