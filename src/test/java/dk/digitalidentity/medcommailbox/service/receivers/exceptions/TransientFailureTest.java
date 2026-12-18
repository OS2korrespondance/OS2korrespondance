package dk.digitalidentity.medcommailbox.service.receivers.exceptions;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.client.ResourceAccessException;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;

import java.io.IOException;
import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The classification that decides whether a sender hears "your message is broken" or hears nothing
 * and gets processed on the next run.
 */
class TransientFailureTest {

	@Test
	void databaseTroubleIsTransient() {
		assertThat(TransientFailure.isTransient(new QueryTimeoutException("statement timed out"))).isTrue();
		assertThat(TransientFailure.isTransient(new CannotCreateTransactionException("no connection"))).isTrue();
	}

	@Test
	void storageAndNetworkTroubleIsTransient() {
		assertThat(TransientFailure.isTransient(NoSuchBucketException.builder().message("gone").build())).isTrue();
		assertThat(TransientFailure.isTransient(new ResourceAccessException("connection refused"))).isTrue();
		assertThat(TransientFailure.isTransient(new SocketTimeoutException("read timed out"))).isTrue();
	}

	/** The interesting case: the real cause is normally several wrappers down. */
	@Test
	void findsTheCauseThroughWrappers() {
		Throwable wrapped = new IllegalStateException("could not archive the message",
				new RuntimeException("upload failed", new IOException("broken pipe")));

		assertThat(TransientFailure.isTransient(wrapped)).isTrue();
	}

	/**
	 * Message-level problems must fall through to a negative acknowledgement, which is what they did
	 * before this classification existed. Getting this wrong would silence rejections that used to be
	 * sent and retry a broken message forever.
	 */
	@Test
	void aMessageWeCannotAcceptIsNotTransient() {
		assertThat(TransientFailure.isTransient(new BadFileSizeException("expected 12 bytes, got 9"))).isFalse();
		assertThat(TransientFailure.isTransient(new RecipientNotFoundException("no such recipient"))).isFalse();
		assertThat(TransientFailure.isTransient(new UnknownReceiverException())).isFalse();
		assertThat(TransientFailure.isTransient(new IllegalArgumentException("not an Emessage"))).isFalse();
	}

	@Test
	void survivesASelfReferentialCauseChain() {
		Throwable looping = new RuntimeException("round and round") {
			@Override
			public synchronized Throwable getCause() {
				return this;
			}
		};

		assertThat(TransientFailure.isTransient(looping)).isFalse();
	}

	@Test
	void handlesNoFailureAtAll() {
		assertThat(TransientFailure.isTransient(null)).isFalse();
	}

}
