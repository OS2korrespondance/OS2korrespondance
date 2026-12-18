package dk.digitalidentity.medcommailbox.model.entity;

import static org.assertj.core.api.Assertions.assertThat;

import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import org.junit.jupiter.api.Test;

class RecipientTest {

	@Test
	void normalizesYdernummerOnPersist() {
		Recipient recipient = new Recipient();
		recipient.setIdentifierCode(IdentifierCode.ydernummer);
		recipient.setIdentifier("12345");

		recipient.normalizeYdernummer();

		assertThat(recipient.getIdentifier()).isEqualTo("012345");
	}

	@Test
	void leavesOtherIdentifierCodesUntouched() {
		Recipient recipient = new Recipient();
		recipient.setIdentifierCode(IdentifierCode.sorkode);
		recipient.setIdentifier("012345");

		recipient.normalizeYdernummer();

		// sorkode må IKKE strip/pad'es som et ydernummer
		assertThat(recipient.getIdentifier()).isEqualTo("012345");
	}

	@Test
	void handlesNullIdentifierCode() {
		Recipient recipient = new Recipient();
		recipient.setIdentifier("12345");

		recipient.normalizeYdernummer();

		assertThat(recipient.getIdentifier()).isEqualTo("12345");
	}
}
