package dk.digitalidentity.medcommailbox.service.ssr;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.properties.Sygesikring;
import dk.digitalidentity.medcommailbox.security.SecurityUtil;
import dk.digitalidentity.medcommailbox.service.cpr.ICprService;
import dk.digitalidentity.medcommailbox.service.cpr.LogHelper;
import dk.digitalidentity.medcommailbox.service.ssr.dto.DoctorLookupDto;
import dk.digitalidentity.medcommailbox.util.YdernummerUtil;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.BrokerSygesikringClient;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.SygesikringClient;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.ServiceplatformFault;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesPayloadRequestType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesRequestType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesResponseType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.YderType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.callcontext.CallContextType;
import jakarta.annotation.PostConstruct;
import jakarta.xml.ws.WebServiceException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@Profile("!SSRServiceMock")
public class SSRService implements ISSRService {

	@Autowired
	private MedcomMailboxConfiguration settings;

	@Autowired
	private ICprService iCprService;

	@Autowired
	private SecurityUtil securityUtil;

	private SygesikringClient client;

	@PostConstruct
	void init() {
		Sygesikring config = settings.getSygesikring();
		if (!config.isEnabled()) {
			log.info("SF0830: Sygesikring lookup disabled — client not initialized");
			return;
		}
		String missing = missingRequiredField(config);
		if (missing != null) {
			log.error("SF0830: required configuration missing ({}) — lookups will return empty", missing);
			return;
		}
		try {
			this.client = BrokerSygesikringClient.create(config);
			log.info("SF0830: using serviceplatform-broker transport ({})", config.getBroker().getBaseUrl());
		} catch (Exception e) {
			log.error("SF0830: failed to initialize client — lookups will return empty", e);
		}
	}

	// Fail-fast på misconfigured deploys: en tom property opdages først ved første
	// rigtige opslag ellers. Broker'en håndterer selv STS-token, signering og mTLS,
	// så der er ingen STS-/keystore-/truststore-config — endpoint-url bruges som
	// wsa:To i envelopen.
	private static String missingRequiredField(Sygesikring config) {
		if (isBlank(config.getBroker().getBaseUrl())) {
			return "broker.base-url";
		}
		if (isBlank(config.getBroker().getApiKey())) {
			return "broker.api-key";
		}
		if (isBlank(config.getEndpointUrl())) {
			return "endpoint-url";
		}
		return null;
	}

	private static boolean isBlank(String s) {
		return s == null || s.isBlank();
	}

	@Override
	public Optional<DoctorLookupDto> lookupDoctor(String cpr) {
		if (!iCprService.validCpr(cpr)) {
			return Optional.empty();
		}

		Sygesikring config = settings.getSygesikring();
		if (!config.isEnabled()) {
			return Optional.empty();
		}
		if (client == null) {
			log.warn("SF0830: lookup attempted but client not initialized");
			return Optional.empty();
		}

		// Serviceplatformens audit-log forventer OnBehalfOfUser. Uden en bruger
		// mister vi audit-sporet, så vi nægter at lave opslaget i stedet.
		String userUuid = currentUserUuid();
		if (userUuid == null) {
			log.warn("SF0830: lookup attempted without authenticated user — refusing");
			return Optional.empty();
		}

		try {
			SygesikringsoplysningerLaesPayloadRequestType payload = new SygesikringsoplysningerLaesPayloadRequestType();
			payload.setPNR(cpr);

			CallContextType callContext = new CallContextType();
			callContext.setOnBehalfOfUser(userUuid);

			SygesikringsoplysningerLaesRequestType request = new SygesikringsoplysningerLaesRequestType();
			request.setCallContext(callContext);
			request.setRequest(payload);

			SygesikringsoplysningerLaesResponseType response = client.sygesikringsoplysningerLaes(request);

			YderType yder = response.getResponse().getNuvaerendeYder();
			if (yder == null) {
				log.info("SF0830: no current GP found for CPR {}", LogHelper.SafeCPR(cpr));
				return Optional.empty();
			}

			return Optional.of(DoctorLookupDto.builder()
					.ydernummer(YdernummerUtil.normalize(yder.getYdernrYder()))
					.praksisbetegnelse(yder.getPrakBetegn())
					.adresse(yder.getAdrYder())
					.telefon(yder.getHvdTlf())
					.build());

		} catch (ServiceplatformFault e) {
			log.warn("SF0830 ServiceplatformFault for CPR {}", LogHelper.SafeCPR(cpr), e);
			return Optional.empty();
		} catch (WebServiceException e) {
			log.warn("SF0830 transport failure for CPR {}", LogHelper.SafeCPR(cpr), e);
			return Optional.empty();
		} catch (RuntimeException e) {
			log.warn("SF0830 unexpected error for CPR {}", LogHelper.SafeCPR(cpr), e);
			return Optional.empty();
		}
	}

	// Vi har ikke en stabil UUID i SAML-claims, så vi udleder en deterministisk UUIDv3
	// ud fra det principal-navn vi har i forvejen. Samme bruger → samme UUID på tværs af
	// requests og restarts.
	//
	// Bemærk: UUID'et er bundet til principal-navnets *format*. Hvis IdP'en ændrer
	// principal-format (fx ved SSO-migration eller skift af NameID-format), får samme
	// bruger et nyt UUID i Serviceplatformens audit-log uden varsel. Hvis vi senere får
	// en stabil ekstern bruger-ID med i SAML-claims, bør den foretrækkes her.
	private String currentUserUuid() {
		String userId = securityUtil.getUserId();
		if (userId == null || userId.isBlank()) {
			return null;
		}
		return UUID.nameUUIDFromBytes(userId.getBytes(StandardCharsets.UTF_8)).toString();
	}
}
