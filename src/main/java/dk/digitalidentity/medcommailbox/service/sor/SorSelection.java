package dk.digitalidentity.medcommailbox.service.sor;

import dk.digitalidentity.medcommailbox.model.entity.SorUnit;
import dk.digitalidentity.medcommailbox.service.sor.SorExtract.EdiType;
import dk.digitalidentity.medcommailbox.service.sor.SorExtract.Location;
import dk.digitalidentity.medcommailbox.service.sor.SorExtract.Unit;
import dk.digitalidentity.medcommailbox.util.YdernummerUtil;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Hvilke lokationsnumre der kan vælges som modtager, og hvad de hedder. */
public final class SorSelection {

	private static final Set<EdiType> CORRESPONDENCE = EnumSet.of(EdiType.DIS91, EdiType.XDIS91, EdiType.FDIS91);
	private static final Set<EdiType> ATTACHMENTS = EnumSet.of(EdiType.FDIS91, EdiType.XBIN01, EdiType.BIN01);

	public record SorRecipient(String ean, String sorCode, String name, String entityType, String institutionName,
							   String street, String postcode, String district, String regionId,
							   boolean canReceiveAttachments, String searchText) {
	}

	public record Result(List<SorRecipient> recipients, List<SorUnit> units) {
	}

	private SorSelection() {
	}

	public static Result select(SorExtract extract) {
		Map<String, List<Unit>> unitsByEan = extract.units().values().stream()
				.collect(Collectors.groupingBy(Unit::ean));

		List<SorRecipient> recipients = new ArrayList<>();
		for (Location location : extract.locations().values()) {
			if (!location.active() || location.internal()) {
				continue;
			}
			Set<EdiType> receives = extract.receives().getOrDefault(location.ean(), Set.of());
			if (receives.stream().noneMatch(CORRESPONDENCE::contains)) {
				continue;
			}
			List<Unit> users = unitsByEan.getOrDefault(location.ean(), List.of());
			Unit shown = shownUnit(users);
			if (shown == null) {
				continue;
			}
			recipients.add(new SorRecipient(location.ean(), shown.sorId(), shown.name(), shown.entityType(),
					shown.institutionName(), join(" ", shown.street(), shown.building()), shown.postcode(),
					shown.district(), location.regionId(), receives.stream().anyMatch(ATTACHMENTS::contains),
					searchText(location.ean(), shown, users)));
		}

		List<SorUnit> units = extract.units().values().stream()
				.map(u -> new SorUnit(u.sorId(), u.sorType(), u.name(), u.entityType(),
						YdernummerUtil.normalize(u.ydernummer()), u.ean()))
				.toList();
		return new Result(recipients, units);
	}

	// Ejer et selskab ("… ApS") nummeret, og arver præcis én klinik det, er det klinikken brugeren kender.
	static Unit shownUnit(List<Unit> users) {
		Unit owner = users.stream()
				.filter(u -> "own".equals(u.eanState()))
				.min(Comparator.comparing(Unit::sorId))
				.orElse(null);
		if (owner == null || !"IE".equals(owner.sorType())) {
			return owner;
		}
		List<Unit> clinics = users.stream()
				.filter(u -> "inherited".equals(u.eanState()) && "SI".equals(u.sorType()))
				.toList();
		return clinics.size() == 1 ? clinics.get(0) : owner;
	}

	// Alle enheder der bruger nummeret, så en klinik kan findes på sit eget navn, selv om nummeret står på selskabet.
	private static String searchText(String ean, Unit shown, List<Unit> users) {
		Set<String> parts = new LinkedHashSet<>();
		parts.add(shown.name());
		users.forEach(u -> parts.add(u.name()));
		parts.add(shown.institutionName());
		parts.add(join(" ", shown.street(), shown.building()));
		parts.add(shown.postcode());
		parts.add(shown.district());
		parts.add(ean);
		users.forEach(u -> parts.add(YdernummerUtil.normalize(u.ydernummer())));
		return parts.stream().filter(Objects::nonNull).collect(Collectors.joining(" ")).toLowerCase(Locale.ROOT);
	}

	private static String join(String separator, String... values) {
		String joined = Stream.of(values).filter(Objects::nonNull).collect(Collectors.joining(separator));
		return joined.isEmpty() ? null : joined;
	}
}
