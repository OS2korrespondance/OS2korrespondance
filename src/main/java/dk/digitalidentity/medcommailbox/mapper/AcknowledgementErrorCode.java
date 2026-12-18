package dk.digitalidentity.medcommailbox.mapper;

import org.hl7.fhir.r4.model.OperationOutcome;

import java.util.List;

/**
 * The coded reasons a negative acknowledgement can give.
 * <p>
 * {@code OperationOutcome.issue.details.coding} carries a <em>required binding</em> to the
 * {@code medcom-acknowledgement-issue-details} value set. Note what that does and does not mean:
 * the binding governs which codes are allowed <em>if</em> a coding is supplied — it does not oblige
 * one. Both {@code issue.details} (0..1) and {@code issue.details.coding} (0..*) are optional, so a
 * negative acknowledgement carrying only {@code details.text} is profile-valid. What the profile
 * genuinely insists on is an OperationOutcome at all: invariant
 * {@code medcom-acknowledgement-1} requires one whenever {@code response.code} is not {@code ok},
 * with {@code issue.severity} and {@code issue.code} both 1..1.
 * <p>
 * Populating the coding is therefore our choice, and worth making: MedCom marks the element
 * {@code mustSupport}, their own error examples all carry one, and a category code alongside the
 * exact text tells the sender more than text alone. It also means that if a code is ever rejected,
 * dropping the coding is a valid retreat.
 * <p>
 * Only MedCom's own codes appear here. The value set is versioned, and Acknowledgement 2.0.3 is
 * built on 1.4.0, which predates the HL7 additions in 1.8.1. See {@link #DATATYPE_WRONG}.
 * <p>
 * The codes are reproduced verbatim from the CodeSystem, typos included
 * ({@code MSG_Element_To_Long}, {@code MSG_Damaged_durin_transport}) — they are the identifiers.
 * <p>
 * No display name is carried. {@code Coding.display} is optional but validated against the
 * CodeSystem, and MedCom's own examples omit it; the human-readable half of the message belongs in
 * {@code details.text}, where the Acknowledgement send protocol asks for the exact error.
 */
public enum AcknowledgementErrorCode {

	/** A coded value was not in the value set the element is bound to. */
	VALUESET_VALUE_UNKNOWN(Systems.MEDCOM_ERROR_CODES, "MSG_VALUESET_VALUE_UNKNOWN", OperationOutcome.IssueType.CODEINVALID),

	/** A coded value was not in the CodeSystem it claims. */
	CODESYSTEM_VALUE_UNKNOWN(Systems.MEDCOM_ERROR_CODES, "MSG_CodeSystem_VALUE_UNKNOWN", OperationOutcome.IssueType.CODEINVALID),

	/** An element exceeded its maximum length. */
	ELEMENT_TOO_LONG(Systems.MEDCOM_ERROR_CODES, "MSG_Element_To_Long", OperationOutcome.IssueType.VALUE),

	/**
	 * An element had the wrong data type — and, for want of a better code, any other way a message
	 * fails its profile: a required element absent, a required slice missing.
	 * <p>
	 * MedCom's nine codes have no entry for "does not conform to the profile". HL7's
	 * {@code MSG_BAD_SYNTAX} would fit, and value set 1.8.1 admits it — but Acknowledgement is
	 * built on value set 1.4.0, which holds MedCom's codes only and rejects it, as does the test bed.
	 * So we stay inside MedCom's list. The precise error goes in
	 * {@code details.text} either way.
	 * <p>
	 * Worth asking MedCom: is there an intended code for invalid content, and are the HL7 codes
	 * admissible in the newer value set?
	 */
	DATATYPE_WRONG(Systems.MEDCOM_ERROR_CODES, "MSG_Datatype_Wrong", OperationOutcome.IssueType.STRUCTURE),

	/** The message was addressed to a location number we do not serve. */
	RECEIVER_IDENTIFIER_UNKNOWN(Systems.MEDCOM_ERROR_CODES, "MSG_Receiver_Identifier_UNKNOWN", OperationOutcome.IssueType.VALUE),

	/** The message carried no receiver identifier at all. */
	RECEIVER_IDENTIFIER_MISSING(Systems.MEDCOM_ERROR_CODES, "MSG_Receiver_Identifier_MISSING", OperationOutcome.IssueType.REQUIRED),

	/** We do not support this message type. */
	RECEIVER_UNABLE_TO_RECEIVE_MESSAGE_TYPE(Systems.MEDCOM_ERROR_CODES, "MSG_RECEIVER_UNABLE_TO_RECEIVE_MSG_TYPE",
			OperationOutcome.IssueType.NOTSUPPORTED),

	/**
	 * The mailbox is temporarily out of operation. The one code that means "try again" rather than
	 * "this message is broken", so it belongs with a transient-error acknowledgement (AR).
	 */
	MAILBOX_OUT_OF_OPERATION(Systems.MEDCOM_ERROR_CODES, "MSG_Mailbox_Out_Of_Operation", OperationOutcome.IssueType.TRANSIENT),

	/** The message arrived damaged. */
	DAMAGED_DURING_TRANSPORT(Systems.MEDCOM_ERROR_CODES, "MSG_Damaged_durin_transport", OperationOutcome.IssueType.STRUCTURE);

	/** Held in a nested class because enum constants are initialised before the enum's static fields. */
	private static final class Systems {
		private static final String MEDCOM_ERROR_CODES =
				"http://medcomfhir.dk/ig/terminology/CodeSystem/medcom-acknowledgement-error-codes";
	}

	private final String system;
	private final String code;
	private final OperationOutcome.IssueType issueType;

	AcknowledgementErrorCode(String system, String code, OperationOutcome.IssueType issueType) {
		this.system = system;
		this.code = code;
		this.issueType = issueType;
	}

	public String getSystem() {
		return system;
	}

	public String getCode() {
		return code;
	}

	public OperationOutcome.IssueType getIssueType() {
		return issueType;
	}

	/**
	 * Classifies profile validation errors into a single code.
	 * <p>
	 * A rejected message usually fails several assertions at once, and the acknowledgement carries
	 * one code, so the most specific classification wins over the generic fallback. The exact
	 * errors go in {@code details.text} regardless — the protocol asks for the precise error, and
	 * the code is only the category.
	 */
	public static AcknowledgementErrorCode classify(List<String> validationErrors) {
		for (String error : validationErrors) {
			String lower = error.toLowerCase();
			if (lower.contains("not in the value set") || lower.contains("none of the codings provided are in")) {
				return VALUESET_VALUE_UNKNOWN;
			}
			if (lower.contains("unknown code") || lower.contains("not in the codesystem")) {
				return CODESYSTEM_VALUE_UNKNOWN;
			}
			if (lower.contains("too long") || lower.contains("maxlength")) {
				return ELEMENT_TOO_LONG;
			}
			if (lower.contains("type mismatch") || lower.contains("wrong type")) {
				return DATATYPE_WRONG;
			}
		}
		return DATATYPE_WRONG;
	}

}
