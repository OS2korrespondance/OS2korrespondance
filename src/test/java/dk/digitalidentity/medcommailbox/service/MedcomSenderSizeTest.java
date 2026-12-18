package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.model.entity.Binary;
import dk.digitalidentity.medcommailbox.model.entity.BinaryMessage;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Grænsen gælder beskeden, ikke den enkelte fil: bilag lægges op ét ad gangen, så flere
 * lovlige uploads kan tilsammen blive til en besked der ikke kan afleveres.
 */
class MedcomSenderSizeTest {

	private static final long MB = 1024 * 1024;

	@Test
	@DisplayName("3.4.9.2: tre bilag på hver 30 MB er tilsammen for meget")
	void attachmentsAreMeasuredTogether() {
		assertThatThrownBy(() -> check(draftWith(30 * MB, 30 * MB, 30 * MB)))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("90 MB")
				.hasMessageContaining("70 MB");
	}

	@Test
	@DisplayName("3.4.9.4: en besked inden for grænsen slipper igennem")
	void aMessageWithinTheLimitPasses() {
		assertThatCode(() -> check(draftWith(30 * MB, 30 * MB)))
				.doesNotThrowAnyException();
	}

	private static void check(Mail draft) {
		ReflectionTestUtils.invokeMethod(new MedcomSenderService(null, null, null, null, null, null, null, null, null, null),
				"rejectIfTooLarge", draft);
	}

	private static Mail draftWith(long... sizes) {
		BinaryMessage message = new BinaryMessage();
		for (long size : sizes) {
			Binary binary = new Binary();
			binary.setOriginalSize(size);
			message.getBinaries().add(binary);
		}
		Mail draft = new Mail();
		draft.setBinaryMessage(message);
		return draft;
	}
}
