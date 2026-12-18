package dk.digitalidentity.medcommailbox.itb;

import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * Configuration for the MedCom ITB (Interoperability Test Bed) driver.
 * <p>
 * The credentials live outside the repository — {@code fhirtest/} is untracked but not
 * gitignored, so a key placed there would be swept up by {@code git add .}. Default location is
 * {@code ~/.config/os2korrespondance/itb.properties}; override with {@code -Ditb.config=<path>}.
 * <p>
 * Expected content:
 * <pre>
 * itb.baseUrl=https://test.itb.medcom.dk
 * itb.apiKey=&lt;organisation API key, "My organization" -&gt; "REST API keys"&gt;
 * # Optional — the organisation we acknowledge as. Defaults are MedCom test values.
 * itb.sender.ean=5790001348120
 * itb.sender.sor=953741000016009
 * itb.sender.name=Plejecenter Herlev
 * </pre>
 * These three must match the test case's {@code ReceiverEAN} / {@code ReceiverSOR} /
 * {@code ReceiverName} system properties in the ITB interface — that is how ITB addresses the
 * message it hands us, and it checks that our acknowledgement comes back from the same party.
 * When the file is absent the ITB tests skip rather than fail, so the build stays green on CI
 * and on developer machines without ITB access.
 */
final class ItbConfig {

	private static final Path DEFAULT_PATH =
			Paths.get(System.getProperty("user.home"), ".config", "os2korrespondance", "itb.properties");

	private final Properties properties;

	private ItbConfig(Properties properties) {
		this.properties = properties;
	}

	/** Returns the configuration, or {@code null} when ITB is not configured on this machine. */
	static ItbConfig loadOrNull() {
		Path path = System.getProperty("itb.config") != null
				? Paths.get(System.getProperty("itb.config"))
				: DEFAULT_PATH;
		if (!Files.isReadable(path)) {
			return null;
		}
		Properties properties = new Properties();
		try (InputStream in = Files.newInputStream(path)) {
			properties.load(in);
		}
		catch (IOException e) {
			throw new IllegalStateException("Cannot read ITB configuration at " + path, e);
		}
		ItbConfig config = new ItbConfig(properties);
		return config.apiKey() == null || config.apiKey().isBlank() ? null : config;
	}

	static boolean isConfigured() {
		return loadOrNull() != null;
	}

	String baseUrl() {
		return properties.getProperty("itb.baseUrl", "https://test.itb.medcom.dk");
	}

	/**
	 * The organisation API key, sent as the {@code ITB-API-KEY} header.
	 * <p>
	 * Falls back to the legacy {@code itb.systemKey} name. That name was a misreading of the ITB
	 * documentation: the key found under "My organization" authenticates the organisation, and
	 * ITB resolves the system from it — the request body's optional {@code system} field is a
	 * separate per-system key we do not hold. Sending our key as {@code system} is rejected with
	 * "Unable to determine system based on the provided information".
	 */
	String apiKey() {
		String apiKey = properties.getProperty("itb.apiKey");
		return apiKey != null ? apiKey : properties.getProperty("itb.systemKey");
	}

	/** The organisation we send acknowledgements as. */
	Sender sender() {
		Sender sender = new Sender();
		sender.setEanIdentifier(properties.getProperty("itb.sender.ean", "5790001348120"));
		sender.setIdentifier(properties.getProperty("itb.sender.sor", "953741000016009"));
		sender.setOrganisationName(properties.getProperty("itb.sender.name", "Plejecenter Herlev"));
		sender.setIdentifierCode(IdentifierCode.lokationsnummer);
		return sender;
	}

}
