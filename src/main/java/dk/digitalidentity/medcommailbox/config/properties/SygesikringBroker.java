package dk.digitalidentity.medcommailbox.config.properties;

import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

// Forbindelsen til serviceplatform-broker'en. Broker'en håndterer STS-token,
// holder-of-key-signering og mTLS — os2korrespondance sender kun en usigneret
// SOAP-envelope.
@Getter
@Setter
@ToString
public class SygesikringBroker {
	// Broker'ens base-URL, fx https://broker.example.dk — /v1/soap/forward appendes
	private String baseUrl;

	// Tenant-API-key udstedt i broker'ens admin-UI; vises kun én gang ved generering —
	// må aldrig med i toString/logs.
	@ToString.Exclude
	private String apiKey;
}
