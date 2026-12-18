package dk.digitalidentity.medcommailbox.model.entity.enums;

import lombok.Getter;

import java.util.Arrays;

/**
 * Category codes for FHIR CareCommunication messages.
 * Based on MedComCareCommunicationCategoryCodes
 * https://medcomfhir.dk/ig/terminology/2.0.2/ValueSet-medcom-careCommunication-categories.html
 *
 * Note: MedCom warns that this ValueSet may change over time as the healthcare sector evolves.
 * Unknown incoming codes should be mapped to OTHER with the original code preserved if possible.
 */
@Getter
public enum CareCommunicationCategory {
	ALCOHOL_AND_DRUG_TREATMENT("alcohol-and-drug-treatment", "Rusmiddelbehandling"),
	ASSISTIVE_DEVICES("assistive-devices", "Hjælpemidler"),
	CARECOORDINATION("carecoordination", "Forløbskoordinering"),
	DECEASE("decease", "Dødsfald"),
	DISCHARGE("discharge", "Udskrivelse"),
	EXAMINATION_RESULTS("examination-results", "Undersøgelsessvar"),
	HEALTHCARE("healthcare", "Sundhedspleje"),
	HOME_CARE_ASSESSMENT("home-care-assessment", "Visitation"),
	MEDICINE("medicine", "Medicin"),
	NURSING("nursing", "Sygepleje"),
	OUTPATIENT("outpatient", "Ambulant"),
	PSYCHIATRY_SOCIAL_DISABILITY("psychiatry-social-disability", "Psykiatri, social, handicap"),
	REGARDING_REFERRAL("regarding-referral", "Vedr. henvisning"),
	TELEMEDICINE("telemedicine", "Telemedicin"),
	TRAINING("training", "Træning"),
	ACUTE_AMBULANT("acute-ambulant", "Akut ambulant"),
	EXTENDED_CARE_RESPONSIBILITY("extended-care-responsibility", "Udvidet behandlingsansvar"),
	OTHER("other", "Andet");

	private final String code;
	private final String displayName;

	CareCommunicationCategory(String code, String displayName) {
		this.code = code;
		this.displayName = displayName;
	}

	/**
	 * Look up a category by its FHIR code value.
	 * Returns null if the code is not recognized.
	 */
	public static CareCommunicationCategory fromCode(String code) {
		if (code == null) {
			return null;
		}
		return Arrays.stream(values())
				.filter(c -> c.code.equals(code))
				.findFirst()
				.orElse(null);
	}
}
