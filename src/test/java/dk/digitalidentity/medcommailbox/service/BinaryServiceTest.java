package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.model.entity.Reference;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BinaryServiceTest {

	@Test
	void downloadFilename_titleWithoutExtension_getsTheFileTypesExtension() {
		assertThat(new BinaryService().getDownloadFilename(reference("TIFF-image-testOfTitle", "tiff"))).isEqualTo("TIFF-image-testOfTitle.tiff");
	}

	@Test
	void downloadFilename_alreadyHasAnExtensionForTheType_isKept() {
		assertThat(new BinaryService().getDownloadFilename(reference("foto.JPG", "jpeg"))).isEqualTo("foto.JPG");
	}

	private static Reference reference(String filename, String extension) {
		Reference reference = new Reference();
		reference.setFilename(filename);
		reference.setObjectExtensionCode(extension);
		return reference;
	}
}
