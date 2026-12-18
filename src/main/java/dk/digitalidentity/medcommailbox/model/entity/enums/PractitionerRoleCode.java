package dk.digitalidentity.medcommailbox.model.entity.enums;

import lombok.Getter;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Practitioner role codes for FHIR CareCommunication messages.
 * Every code in the two CodeSystems behind the MedComCorePractitionerRoles ValueSet
 * (terminology v2.0.1); only the ValueSet's own codes are offered when sending:
 * - MedComCorePractitionerRolesAutorisationsregistret
 * - MedComCorePractitionerRolesSKSadministrativ
 *
 * https://medcomfhir.dk/ig/terminology/2.0.2/ValueSet-medcom-core-PractitionerRoles.html
 * Note: The FHIR profile also allows free-text roles via PractitionerRole.code.text
 * when none of these codes apply. Use the authorRoleText field on Mail for that case.
 */
@Getter
public enum PractitionerRoleCode {

	// From Autorisationsregistret
	AMBULANCEBEHANDLER("ambulancebehandler", "Ambulancebehandler"),
	LAEGE("laege", "Læge"),
	OSTEOPAT("osteopat", "Osteopat"),
	BEHANDLERFARMACEUT("behandlerfarmaceut", "Behandlerfarmaceut"),
	KLINISK_DIAETIST("kliniskdiaetist", "Klinisk diætist"),
	OPTIKER_OG_OPTOMETRIST("optikerogoptometrist", "Optiker og optometrist"),

	// From SKS Administrativ-Personaleklassifikation
	SPECIALLAEGE("speciallaege", "Speciallæge"),
	SPECIALLAEGE_I_PRAKSIS("speciallaegeipraksis", "Speciallæge i praksis"),
	CHEFLAEGE("cheflaege", "Cheflæge"),
	OVERLAEGE("overlaege", "Overlæge"),
	AFDELINGSLAEGE("afdelingslaege", "Afdelingslæge"),
	SYGEHUSLAEGE("sygehuslaege", "Sygehuslæge"),
	SYGEPLEJERSKE("sygeplejerske", "Sygeplejerske"),
	SUNDHEDSPLEJERSKE("sundhedsplejerske", "Sundhedsplejerske"),
	SOCIAL_OG_SUNDHEDSASSISTENT("socialogsundhedsassistent", "Social- og sundhedsassistent"),
	SOCIAL_OG_SUNDHEDSMEDHJAELPER("socialogsundhedsmedhjaelper", "Social- og sundhedsmedhjælper"),
	SYGEHJAELPER("sygehjaelper", "Sygehjælper"),
	PLEJER("plejer", "Plejer"),
	PLEJEHJEMSASSISTENT("plejehjemsassistent", "Plejehjemsassistent"),
	TANDLAEGE("tandlaege", "Tandlæge"),
	KLINISK_TANDTEKNIKER("klinisktandtekniker", "Klinisk tandtekniker"),
	TANDPLEJER("tandplejer", "Tandplejer"),
	FARMACEUT("farmaceut", "Farmaceut"),
	APOTEKER("apoteker", "Apoteker"),
	PSYKOLOG("psykolog", "Psykolog"),
	JORDEMODER("jordemoder", "Jordemoder"),
	FYSIOTERAPEUT("fysioterapeut", "Fysioterapeut"),
	ERGOTERAPEUT("ergoterapeut", "Ergoterapeut"),
	BIOANALYTIKER("bioanalytiker", "Bioanalytiker"),
	RADIOGRAF("radiograf", "Radiograf"),
	DIAETIST("diaetist", "Diætist"),
	DIAETISTASSISTENT("diaetistassistent", "Diætistassistent"),
	AUDILOGIASSISTENT("audilogiassistent", "Audilogiassistent"),
	NEUROFYSIOLOGASSISTENT("neurofysiologassistent", "Neurofysiologassistent"),
	KIROPRAKTOR("kiropraktor", "Kiropraktor"),
	ZONETERAPEUT("zoneterapeut", "Zoneterapeut"),
	PSYKOTERAPEUT("psykoterapeut", "Psykoterapeut"),
	AUDIOLOGOPAED("audiologopaed", "Audiologopæd"),
	LAEGESEKRETAER("laegesekretaer", "Lægesekretær"),
	LEDENDE_LAEGESEKRETAER("ledendelaegesekretaer", "Ledende lægesekretær"),
	SYGEPLEJESEKRETAER("sygeplejesekretaer", "Sygeplejesekretær"),
	FODTERAPEUT("fodterapeut", "Fodterapeut"),
	SOCIALRAADGIVER("socialraadgiver", "Socialrådgiver"),
	LEDENDE_SOCIALRAADGIVER("ledendesocialraadgiver", "Ledende socialrådgiver"),
	LAERER("laerer", "Lærer"),
	PAEDAGOG("paedagog", "Pædagog"),
	BESKAEFTIGELSESVEJLEDER("beskaeftigelsesvejleder", "Beskæftigelsesvejleder"),
	OPTIKER("optiker", "Optiker"),
	BANDAGIST("bandagist", "Bandagist"),
	SKOMAGER("skomager", "Skomager");

	private final String code;
	private final String displayName;

	/**
	 * Legacy codes with typos that MedCom kept for backward compatibility in v2.0.1.
	 * These map to the same enum value as the corrected code.
	 */
	private static final Map<String, PractitionerRoleCode> LEGACY_CODES = Map.of(
			"pyskolog", PSYKOLOG,
			"socialogsundhedsmehjaelper", SOCIAL_OG_SUNDHEDSMEDHJAELPER,
			"sygeplejesekretear", SYGEPLEJESEKRETAER
	);

	PractitionerRoleCode(String code, String displayName) {
		this.code = code;
		this.displayName = displayName;
	}

	/**
	 * Look up a practitioner role by its FHIR code value.
	 * Handles both current and legacy (typo) codes from MedCom.
	 * Returns null if the code is not recognized — in that case,
	 * the free-text value from PractitionerRole.code.text should be
	 * stored in Mail.authorRoleText instead.
	 */
	public static PractitionerRoleCode fromCode(String code) {
		if (code == null) {
			return null;
		}

		PractitionerRoleCode legacy = LEGACY_CODES.get(code);
		if (legacy != null) {
			return legacy;
		}

		return Arrays.stream(values())
				.filter(r -> r.code.equals(code))
				.findFirst()
				.orElse(null);
	}

	/**
	 * Returns all valid FHIR codes for this role, including legacy variants.
	 * Useful for validation or documentation purposes.
	 */
	public List<String> getAllCodes() {
		List<String> legacyCodes = LEGACY_CODES.entrySet().stream()
				.filter(e -> e.getValue() == this)
				.map(Map.Entry::getKey)
				.toList();

		if (legacyCodes.isEmpty()) {
			return List.of(code);
		}

		List<String> all = new ArrayList<>();
		all.add(code);
		all.addAll(legacyCodes);
		return List.copyOf(all);
	}

	private static final java.util.Set<PractitionerRoleCode> AUTORISATIONSREGISTRET_CODES =
			java.util.Set.of(AMBULANCEBEHANDLER, LAEGE, OSTEOPAT, BEHANDLERFARMACEUT, KLINISK_DIAETIST, OPTIKER_OG_OPTOMETRIST);

	public boolean isAutorisationsregistret() {
		return AUTORISATIONSREGISTRET_CODES.contains(this);
	}

	// Outside the ValueSet: shown when received, but a receiver following the ValueSet may not know them.
	private static final java.util.Set<PractitionerRoleCode> OUTSIDE_VALUE_SET =
			java.util.Set.of(BEHANDLERFARMACEUT, KLINISK_DIAETIST, OPTIKER_OG_OPTOMETRIST);

	public static List<PractitionerRoleCode> selectable() {
		return Arrays.stream(values())
				.filter(r -> !OUTSIDE_VALUE_SET.contains(r))
				.sorted(Comparator.comparing(PractitionerRoleCode::getDisplayName, Collator.getInstance(Locale.forLanguageTag("da"))))
				.toList();
	}
}
