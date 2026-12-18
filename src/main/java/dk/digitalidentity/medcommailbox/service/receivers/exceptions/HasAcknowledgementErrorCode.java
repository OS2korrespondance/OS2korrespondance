package dk.digitalidentity.medcommailbox.service.receivers.exceptions;

import dk.digitalidentity.medcommailbox.mapper.AcknowledgementErrorCode;

/**
 * Implemented by exceptions that know which coded reason belongs in the negative acknowledgement
 * they cause.
 * <p>
 * The receivers share one {@code negativeReceipt(MedcomXml, Exception)} entry point across message
 * formats, so the code travels on the exception rather than in the signature. An exception that
 * does not implement this falls back to a generic code.
 */
public interface HasAcknowledgementErrorCode {

	AcknowledgementErrorCode getAcknowledgementErrorCode();

}
