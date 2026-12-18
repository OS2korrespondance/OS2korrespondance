package dk.digitalidentity.medcommailbox.service.receivers.exceptions;

import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.client.RestClientException;
import software.amazon.awssdk.core.exception.SdkException;

import java.io.IOException;
import java.util.List;

/**
 * Tells a failure in our own infrastructure apart from a message we cannot accept.
 * <p>
 * The distinction matters because the two call for opposite answers. A message that breaks its
 * profile deserves a negative acknowledgement — "do not send this again, it is wrong" — and should
 * not be retried. A database outage deserves silence and another attempt: the message is fine, we
 * were not. Answering the latter with a negative acknowledgement tells a municipality their valid
 * message is permanently broken, and marking the file failed means we never look at it again.
 * <p>
 * The list is a deliberate allow-list rather than the inverse. Anything unrecognised keeps the
 * existing behaviour — a negative acknowledgement — so adding this cannot silence a rejection that
 * used to be sent. {@link BadFileSizeException} and {@link RecipientNotFoundException} are genuine
 * message-level problems and are meant to fall through.
 */
public final class TransientFailure {

	private static final List<Class<? extends Throwable>> INFRASTRUCTURE = List.of(
			DataAccessException.class,   // Spring's wrapper for anything the database refuses
			TransactionException.class,  // no connection, rollback, timeout
			SdkException.class,          // S3 unreachable or refusing
			RestClientException.class,   // an outbound lookup we depend on is down
			IOException.class);          // network and stream trouble beneath the above

	private TransientFailure() {
	}

	/**
	 * Whether the failure, or anything it wraps, looks like our infrastructure rather than the
	 * message. Walks the cause chain because the interesting exception is usually wrapped several
	 * layers down by Spring or the AWS SDK.
	 */
	public static boolean isTransient(Throwable failure) {
		Throwable cause = failure;
		while (cause != null) {
			for (Class<? extends Throwable> type : INFRASTRUCTURE) {
				if (type.isInstance(cause)) {
					return true;
				}
			}
			// A cause that points at itself would otherwise loop forever.
			cause = cause.getCause() == cause ? null : cause.getCause();
		}
		return false;
	}

}
