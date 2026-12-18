package dk.digitalidentity.medcommailbox.service.receivers.exceptions;

import dk.digitalidentity.medcommailbox.mapper.AcknowledgementErrorCode;

import java.util.List;

/**
 * An incoming FHIR message that does not conform to the MedCom profiles it declares.
 * <p>
 * The message carries every validation error, not just the first: the Acknowledgement send protocol
 * requires the negative acknowledgement to hold "the exact error within the message", and a broken
 * message usually breaks in more than one place at once.
 */
public class InvalidFhirMessageException extends RuntimeException implements HasAcknowledgementErrorCode {

	private final AcknowledgementErrorCode errorCode;

	public InvalidFhirMessageException(List<String> validationErrors) {
		super(String.join("\n", validationErrors));
		this.errorCode = AcknowledgementErrorCode.classify(validationErrors);
	}

	@Override
	public AcknowledgementErrorCode getAcknowledgementErrorCode() {
		return errorCode;
	}

}
