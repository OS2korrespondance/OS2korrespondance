package dk.digitalidentity.medcommailbox.config.properties;

import java.util.Objects;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class VersionConfiguration {
	private String version = "2026 r3";
	private String latestVersion = "2026 r3";

	public boolean isLatest() {
		return Objects.equals(version, latestVersion);
	}
}
