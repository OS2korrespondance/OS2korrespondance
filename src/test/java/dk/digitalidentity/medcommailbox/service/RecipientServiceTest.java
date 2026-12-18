package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.dao.RecipientDao;
import dk.digitalidentity.medcommailbox.dao.SorUnitDao;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.SorUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecipientServiceTest {

	@Mock
	private RecipientDao recipientDao;
	@Mock
	private SorUnitDao sorUnitDao;

	@InjectMocks
	private RecipientService service;

	@Test
	void ydernummerFindsTheLocationNumberOfTheDoctorsUnit() {
		Recipient doctor = recipient(1, "Lægehuset", null);
		doctor.setActive(true);
		// SF0830 svarer uden foranstillet nul; SOR har seks cifre.
		when(sorUnitDao.findByYdernummer("012345"))
				.thenReturn(List.of(new SorUnit("1", "OE", "Læge", "almen lægepraksis", "012345", "5790000000001")));
		when(recipientDao.findByEanIdentifier("5790000000001")).thenReturn(Optional.of(doctor));

		assertThat(service.findSelectableByYdernummer("12345")).contains(doctor);
	}

	@Test
	void ydernummerWithoutUnitFindsNothing() {
		when(sorUnitDao.findByYdernummer("999999")).thenReturn(List.of());

		assertThat(service.findSelectableByYdernummer("999999")).isEmpty();
	}

	@Test
	void usedBeforeSameRegionBeforeOtherRegion() {
		Recipient other = recipient(1, "A andet sted", "1082");
		Recipient sameRegion = recipient(2, "B i regionen", "1084");
		Recipient used = recipient(3, "C brugt før", "1082");
		List<Recipient> hits = new ArrayList<>(List.of(other, sameRegion, used));

		hits.sort(RecipientService.ranking(Set.of(3L), "1084"));

		assertThat(hits).containsExactly(used, sameRegion, other);
	}

	private static Recipient recipient(long id, String name, String region) {
		Recipient recipient = new Recipient();
		recipient.setId(id);
		recipient.setFullOrganisationName(name);
		recipient.setRegionId(region);
		return recipient;
	}
}
