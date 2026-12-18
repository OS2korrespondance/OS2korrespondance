package dk.digitalidentity.medcommailbox.tasks;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.service.sor.SorImportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Slf4j
@Component
@EnableScheduling
@RequiredArgsConstructor
public class SorImportTask {

	private final MedcomMailboxConfiguration config;
	private final SorImportService sorImportService;

	// Hentes ugentligt, men tjekkes hver nat, så en fejlet import prøves igen. Seks dage, så ugens kørsel ikke skubbes af sekunder.
	@Scheduled(cron = "${medcom-mailbox.sor.cron:0 15 5 * * *}")
	public void nightlyCheck() {
		if (enabled()) {
			sorImportService.importIfNotDoneSince(LocalDateTime.now().minusDays(6));
		}
	}

	// En ny installation skal ikke vente op til en uge på sin første modtagerliste, men en genstart henter ikke igen.
	@Scheduled(initialDelay = 60_000, fixedDelay = Long.MAX_VALUE)
	public void atStartup() {
		if (enabled()) {
			sorImportService.importIfNotDoneSince(LocalDateTime.now().minusWeeks(1));
		}
	}

	private boolean enabled() {
		if (!config.isSchedulingEnabled()) {
			log.debug("Scheduled jobs are disabled on this instance");
			return false;
		}
		return config.getSor().isEnabled();
	}
}
