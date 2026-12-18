package dk.digitalidentity.medcommailbox.config;

import dk.digitalidentity.medcommailbox.config.properties.AppManager;
import dk.digitalidentity.medcommailbox.config.properties.Cpr;
import dk.digitalidentity.medcommailbox.config.properties.Email;
import dk.digitalidentity.medcommailbox.config.properties.Sor;
import dk.digitalidentity.medcommailbox.config.properties.SwaggerConfiguration;
import dk.digitalidentity.medcommailbox.config.properties.Sygesikring;
import java.util.ArrayList;
import java.util.List;

import dk.digitalidentity.medcommailbox.config.properties.VersionConfiguration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.stereotype.Component;

@Component
@Getter
@Setter
@ConfigurationProperties(prefix = "medcom-mailbox")
public class MedcomMailboxConfiguration {
	private boolean schedulingEnabled = true;
	private S3 s3 = new S3();
	private List<Sender> senders = new ArrayList<>();
	private int daysBeforeDeletion = 30;
	private String municipality;
	private String logDeleteAfter = "13M";
	private String adminRoleId;
	private String userRoleId;
	private String sendOnlyRoleId;
	private String locationNumberConstraintName = "http://os2korrespondance.dk/constraints/lokationsnummer/1";
	private boolean allowAttachments = false;
	private boolean createArchives = true;
	private String s3EncryptionKey = null;
	@NestedConfigurationProperty
	private Cpr cpr = new Cpr();
	@NestedConfigurationProperty
	private Sygesikring sygesikring = new Sygesikring();
	@NestedConfigurationProperty
	private Sor sor = new Sor();
	private Email email = new Email();
	private boolean downloadAsPdf = true;
	@NestedConfigurationProperty
	private SwaggerConfiguration swagger = new SwaggerConfiguration();
	private boolean oldArchiveStrategy = false;
	private boolean fhirEnabled = false;
	/**
	 * Validate incoming FHIR messages against the MedCom profiles and answer a non-conforming one
	 * with a negative acknowledgement instead of loading it. Required by the Acknowledgement send
	 * protocol, hence on by default wherever {@link #fhirEnabled} is on; the switch exists so a
	 * deployment drowning in rejections from one sender can fall back while that is sorted out.
	 * Costs about a second on the first message while the validation chain is built.
	 */
	private boolean fhirValidateIncoming = true;
	@NestedConfigurationProperty
	private VersionConfiguration versionConfiguration = new VersionConfiguration();
	@NestedConfigurationProperty
	private AppManager appManager = new AppManager();
}
