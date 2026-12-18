package dk.digitalidentity.medcommailbox.config.properties;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class Sor {
	private boolean enabled = true;
	private String url = "https://sor-filer.sundhedsdata.dk/sor2_produktion/V1_00/data/Sor_complete.zip";
	// Fjerner SOR legitimt flere modtagere på én gang, kan grænsen hæves; 100 slår den fra.
	private int maxDeactivationPercent = 10;
}
