package dk.digitalidentity.medcommailbox.tasks;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.service.appmanager.AppManagerService;
import dk.digitalidentity.medcommailbox.service.appmanager.dto.ApplicationApiDTO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

@Component
@EnableScheduling
public class CheckVersionTask {

	@Autowired
	private AppManagerService appManagerService;
	
	@Autowired
	private MedcomMailboxConfiguration configuration;

	// check for a new version once per hour
	@Scheduled(initialDelay = 1000, fixedDelay = 60 * 60 * 1000)
	public void checkVersion() {
		if (!StringUtils.hasLength(configuration.getAppManager().getUrl())) {
			return;
		}
		
		List<ApplicationApiDTO> applications = appManagerService.getApplications();
		if (applications == null) {
			return;
		}

		for (ApplicationApiDTO app : applications) {
			if (Objects.equals(app.getIdentifier(), "os2korrespondance")) {
				configuration.getVersionConfiguration().setLatestVersion(app.getNewestVersion());
			}
		}
	}
}
