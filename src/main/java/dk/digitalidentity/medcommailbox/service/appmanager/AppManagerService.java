package dk.digitalidentity.medcommailbox.service.appmanager;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.service.appmanager.dto.ApplicationApiDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;

@Slf4j
@Service
public class AppManagerService {

	@Autowired
	private MedcomMailboxConfiguration configuration;

	public List<ApplicationApiDTO> getApplications() {
		RestClient restClient = RestClient.builder()
				.defaultHeader("Content-Type", "application/json")
				.build();

		String appManagerUrl = configuration.getAppManager().getUrl();
		if (!appManagerUrl.endsWith("/")) {
			appManagerUrl += "/";
		}

		appManagerUrl += "applications";

		try {
			List<ApplicationApiDTO> response = restClient
					.get()
					.uri(appManagerUrl)
					.retrieve()
					.body(new ParameterizedTypeReference<List<ApplicationApiDTO>>() {});

			return response;
		}
		catch (RestClientException ex) {
			log.warn("Failed to call AppManager API.", ex);
			return null;
		}
	}
}
