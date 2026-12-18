package dk.digitalidentity.medcommailbox.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PatientIdentifierTest {

	@Test
	void personnummerAndReplacementAreBothValid() {
		assertThat(PatientIdentifier.isValid("2509479989")).isTrue();
		assertThat(PatientIdentifier.isValid("0703921VJ6")).isTrue();   // MedComs X-eCPR-eksempel
		assertThat(PatientIdentifier.isValid("3213479989")).isFalse();  // måned 13
		assertThat(PatientIdentifier.isValid("25094799")).isFalse();
	}

	@Test
	void displayDashesOnlyAPersonnummer() {
		assertThat(PatientIdentifier.display("2509479989", false)).isEqualTo("CPR 250947-9989");
		assertThat(PatientIdentifier.display("0703921VJ6", true)).isEqualTo("e-CPR 0703921VJ6");
	}

	@Test
	void normalizeRemovesTheDashFromANumberButLeavesOtherTextAlone() {
		assertThat(PatientIdentifier.normalize(" 250947-9989 ")).isEqualTo("2509479989");
		assertThat(PatientIdentifier.normalize("070392-1VJ6")).isEqualTo("0703921VJ6");
		assertThat(PatientIdentifier.normalize("250947-99")).isEqualTo("25094799");   // søgning mens man skriver
		assertThat(PatientIdentifier.normalize("Opfølgning - 2")).isEqualTo("Opfølgning - 2");
	}

	@Test
	void onlyTheOneWithLettersIsAReplacement() {
		assertThat(PatientIdentifier.isReplacement("1206550VK9")).isTrue();
		assertThat(PatientIdentifier.isReplacement("2509479989")).isFalse();
	}
}
