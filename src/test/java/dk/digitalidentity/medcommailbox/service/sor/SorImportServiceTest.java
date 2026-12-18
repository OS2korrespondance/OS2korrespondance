package dk.digitalidentity.medcommailbox.service.sor;

import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.service.sor.SorSelection.SorRecipient;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SorImportServiceTest {

	@Test
	void firstImportDeactivatesManualRecipientsWithoutStopping() {
		Recipient manual = recipient("5790000000099", false);

		SorImportService.Plan plan = SorImportService.plan(List.of(manual), List.of(sor("5790000000001")), 10);

		assertThat(plan.toDeactivate()).containsExactly(manual);
		assertThat(plan.toCreate()).extracting(SorRecipient::ean).containsExactly("5790000000001");
	}

	@Test
	void laterImportStopsWhenMoreThanTheLimitWouldDisappear() {
		List<Recipient> fromSor = IntStream.range(0, 10).mapToObj(i -> recipient("579000000001" + i, true)).toList();

		// 1 af 10 forsvinder: 10 % er tilladt.
		List<SorRecipient> oneGone = fromSor.stream().skip(1).map(r -> sor(r.getEanIdentifier())).toList();
		assertThat(SorImportService.plan(fromSor, oneGone, 10).toDeactivate()).hasSize(1);

		// 2 af 10 forsvinder: over grænsen.
		List<SorRecipient> twoGone = fromSor.stream().skip(2).map(r -> sor(r.getEanIdentifier())).toList();
		assertThatThrownBy(() -> SorImportService.plan(fromSor, twoGone, 10))
				.isInstanceOf(SorImportService.TooManyDeactivatedException.class);
	}

	private static Recipient recipient(String ean, boolean fromSor) {
		Recipient recipient = new Recipient();
		recipient.setEanIdentifier(ean);
		recipient.setActive(true);
		recipient.setSorUpdated(fromSor ? LocalDateTime.now() : null);
		return recipient;
	}

	private static SorRecipient sor(String ean) {
		return new SorRecipient(ean, "1", "Enhed", "klinisk enhed", null, null, null, null, null, true, "enhed");
	}
}
