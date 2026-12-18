package dk.digitalidentity.medcommailbox.model.entity.enums;

/** Hvad en modtaget besked er, læst af Provenance-aktiviteten på beskedens nyeste afsnit. */
public enum MessageKind {
	NEW("Ny"),
	REPLY("Svar"),
	FORWARD("Videresendt");

	private final String displayValue;

	MessageKind(String displayValue) {
		this.displayValue = displayValue;
	}

	public String getDisplayValue() {
		return displayValue;
	}
}
