package dk.digitalidentity.medcommailbox.tasks;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.service.MedcomLogService;
import dk.digitalidentity.medcommailbox.service.MedcomSenderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ResendUnacknowledgedTaskTest {

	private final MedcomMailboxConfiguration config = new MedcomMailboxConfiguration();
	private final MedcomLogService logService = mock(MedcomLogService.class);
	private final MedcomSenderService senderService = mock(MedcomSenderService.class);
	private final ResendUnacknowledgedTask task = new ResendUnacknowledgedTask();

	@BeforeEach
	void setUp() {
		ReflectionTestUtils.setField(task, "config", config);
		ReflectionTestUtils.setField(task, "medcomLogService", logService);
		ReflectionTestUtils.setField(task, "medcomSenderService", senderService);
	}

	@Test
	void resendsMessagesUnacknowledgedForTwoHours() {
		when(logService.getAwaitingAcknowledgement(any(), anyInt())).thenReturn(List.of(sentMessage("env-1", "letter-1")));
		ArgumentCaptor<LocalDateTime> sentBefore = ArgumentCaptor.forClass(LocalDateTime.class);

		task.resendUnacknowledged();

		verify(logService).getAwaitingAcknowledgement(sentBefore.capture(), anyInt());
		assertThat(ChronoUnit.MINUTES.between(sentBefore.getValue(), LocalDateTime.now()))
				.as("governance 020 sets the window at 120 minutes")
				.isEqualTo(120);
		verify(senderService).resendFhirMessage("env-1", "letter-1");
	}

	@Test
	void doesNothingWhereSchedulingIsDisabled() {
		config.setSchedulingEnabled(false);

		task.resendUnacknowledged();

		verifyNoInteractions(logService);
		verify(senderService, never()).resendFhirMessage(any(), any());
	}

	private static MedcomLog sentMessage(String envelopeIdentifier, String letterIdentifier) {
		MedcomLog sent = new MedcomLog();
		sent.setEnvelopeIdentifier(envelopeIdentifier);
		sent.setLetterIdentifier(letterIdentifier);
		return sent;
	}
}
