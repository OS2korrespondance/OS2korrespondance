package dk.digitalidentity.medcommailbox.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Patientens nummer er enten et personnummer eller et erstatningsnummer. Begge er ti tegn der
 * begynder med en fødselsdato; erstatningsnummeret har bogstaver i de sidste fire.
 */
public final class PatientIdentifier {

	private static final Pattern WRITTEN = Pattern.compile("\\s*(\\d{6})[\\s-]*([\\p{L}\\p{N}]{0,4})\\s*");

	private PatientIdentifier() {
	}

	/** Brugeren indsætter nummeret som det vises, med bindestreg; alt andet end et nummer returneres urørt. */
	public static String normalize(String input) {
		if (input == null) {
			return null;
		}
		Matcher written = WRITTEN.matcher(input);
		return written.matches() ? written.group(1) + written.group(2) : input;
	}

	public static boolean isValid(String identifier) {
		return identifier != null && identifier.length() == 10 && validBirthdate(identifier)
				&& (allDigits(identifier.substring(6)) || isReplacement(identifier));
	}

	/** Kun til visning: brugeren skal kunne skelne patientens nummer fra de andre talrækker på siden. */
	public static String display(String identifier, boolean alternative) {
		if (identifier == null) {
			return "";
		}
		return (alternative ? "e-CPR " : "CPR ") + formatted(identifier, alternative);
	}

	/** Kun til visning; det der gemmes og sendes er uden bindestreg. */
	public static String formatted(String identifier, boolean alternative) {
		return !alternative && identifier != null && identifier.length() == 10 && allDigits(identifier)
				? identifier.substring(0, 6) + "-" + identifier.substring(6)
				: identifier;
	}

	/** X-eCPR og D-eCPR har bogstaver hvor personnummeret har cifre. */
	public static boolean isReplacement(String identifier) {
		if (identifier == null || identifier.length() != 10) {
			return false;
		}
		String last = identifier.substring(6);
		return last.chars().allMatch(Character::isLetterOrDigit)
				&& last.chars().anyMatch(Character::isLetter);
	}

	private static boolean validBirthdate(String identifier) {
		String date = identifier.substring(0, 6);
		if (!allDigits(date)) {
			return false;
		}
		int day = Integer.parseInt(date.substring(0, 2));
		int month = Integer.parseInt(date.substring(2, 4));
		return day >= 1 && day <= 31 && month >= 1 && month <= 12;
	}

	private static boolean allDigits(String text) {
		return text.chars().allMatch(Character::isDigit);
	}
}
