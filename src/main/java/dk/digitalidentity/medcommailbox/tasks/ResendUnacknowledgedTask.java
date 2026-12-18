package dk.digitalidentity.medcommailbox.tasks;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.service.MedcomLogService;
import dk.digitalidentity.medcommailbox.service.MedcomSenderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Governance 020: en besked skal sendes igen når kvitteringen udebliver i 120 minutter. Modtagerens
 * applikation har ikke svaret, og det kan kun ses her — kvitteringen ligger i payloaden VANS ikke åbner.
 */
@Slf4j
@Component
@EnableScheduling
public class ResendUnacknowledgedTask {

	private static final int ACKNOWLEDGEMENT_TIMEOUT_MINUTES = 120;

	@Autowired
	private MedcomMailboxConfiguration config;

	@Autowired
	private MedcomLogService medcomLogService;

	@Autowired
	private MedcomSenderService medcomSenderService;

	@Scheduled(cron = "${medcom-mailbox.resend-unacknowledged-task-cron:0 */5 * * * *}")
	public void resendUnacknowledged() {
		if (!config.isSchedulingEnabled()) {
			log.debug("Scheduled jobs are disabled on this instance");
			return;
		}

		LocalDateTime sentBefore = LocalDateTime.now().minusMinutes(ACKNOWLEDGEMENT_TIMEOUT_MINUTES);
		List<MedcomLog> awaiting = medcomLogService.getAwaitingAcknowledgement(sentBefore, MedcomSenderService.MAX_RESENDS);
		if (awaiting.isEmpty()) {
			return;
		}

		log.info("Resending {} messages that have been awaiting an acknowledgement for more than {} minutes",
				awaiting.size(), ACKNOWLEDGEMENT_TIMEOUT_MINUTES);
		for (MedcomLog sentLog : awaiting) {
			medcomSenderService.resendFhirMessage(sentLog.getEnvelopeIdentifier(), sentLog.getLetterIdentifier());
		}
	}
}
