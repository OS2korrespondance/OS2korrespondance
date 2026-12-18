package dk.digitalidentity.medcommailbox.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ThymeleafFormattersTest {

	@Test
	void linkUrl_keepsHttpAndDropsOtherSchemes() {
		assertThat(ThymeleafFormatters.linkUrl("https://medcom.dk/")).isEqualTo("https://medcom.dk/");
		assertThat(ThymeleafFormatters.linkUrl(" JavaScript:alert(1)")).isNull();
		assertThat(ThymeleafFormatters.linkUrl("file://host/share/x")).isNull();
	}
}
