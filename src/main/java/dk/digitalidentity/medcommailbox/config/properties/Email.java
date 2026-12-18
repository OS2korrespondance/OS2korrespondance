package dk.digitalidentity.medcommailbox.config.properties;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class Email {
	private boolean enabled = true;
	private String from;
	private String fromName;
	private String username;
	private String password;
	private String host;
	private String port = "465";
	private String protocol = "smtps";
	private boolean auth = true;
	private boolean startTlsEnabled = true;
	private boolean startTlsRequired = true;
}
