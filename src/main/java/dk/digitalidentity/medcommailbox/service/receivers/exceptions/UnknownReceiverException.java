package dk.digitalidentity.medcommailbox.service.receivers.exceptions;

import dk.digitalidentity.medcommailbox.mapper.AcknowledgementErrorCode;

public class UnknownReceiverException extends RuntimeException implements HasAcknowledgementErrorCode {

	@Override
	public AcknowledgementErrorCode getAcknowledgementErrorCode() {
		return AcknowledgementErrorCode.RECEIVER_IDENTIFIER_UNKNOWN;
	}

}
