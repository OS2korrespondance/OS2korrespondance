package dk.digitalidentity.medcommailbox.config.properties;

import lombok.Getter;
import lombok.Setter;

// SF0830-opslag går via serviceplatform-broker'en (broker.*), som håndterer
// KOMBIT-STS-token, holder-of-key-signering og mTLS — os2korrespondance sender
// kun en usigneret SOAP-envelope. Rollback til in-process WS-Trust sker via
// det gamle container-image.
@Getter
@Setter
public class Sygesikring {
	private boolean enabled = false;

	// SF0830 service endpoint — bruges som wsa:To i envelopen
	private String endpointUrl;

	private int connectTimeoutMs = 3000;
	private int readTimeoutMs = 5000;

	private SygesikringBroker broker = new SygesikringBroker();
}
