package dk.digitalidentity.medcommailbox.service.sor;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** De dele af SOR's natlige udtræk, modtagerlisten bygges af. Kun rækker der gælder i dag. */
public record SorExtract(Map<String, Location> locations, Map<String, Set<EdiType>> receives, Map<String, Unit> units) {

	public enum EdiType { DIS91, XDIS91, FDIS91, XBIN01, BIN01 }

	public record Location(String ean, boolean active, boolean internal, String regionId, LocalDate fromDate) {
	}

	public record Unit(String sorId, String sorType, String name, String entityType, String institutionName,
					   String ydernummer, String ean, String eanState, String street, String building,
					   String postcode, String district, LocalDate fromDate) {
	}

	static final String LOCATIONS = "LocationsCodes.csv";
	static final String EDI_TYPES = "LocationsCodeEDITypeMap.csv";
	static final String ENTITIES = "SOREntity.csv";

	public static SorExtract read(InputStream zip, LocalDate today) throws IOException {
		Map<String, Location> locations = new HashMap<>();
		Map<String, Set<EdiType>> receives = new HashMap<>();
		Map<String, Unit> units = new HashMap<>();
		Set<String> seen = new HashSet<>();

		ZipInputStream in = new ZipInputStream(zip);
		ZipEntry entry;
		while ((entry = in.getNextEntry()) != null) {
			switch (entry.getName()) {
				case LOCATIONS -> readLocations(in, today, locations);
				case EDI_TYPES -> readEdiTypes(in, today, receives);
				case ENTITIES -> readUnits(in, today, units);
				default -> { }
			}
			seen.add(entry.getName());
		}
		for (String required : List.of(LOCATIONS, EDI_TYPES, ENTITIES)) {
			if (!seen.contains(required)) {
				throw new IOException(required + " mangler i udtrækket");
			}
		}
		return new SorExtract(locations, receives, units);
	}

	private static void readLocations(InputStream in, LocalDate today, Map<String, Location> locations) throws IOException {
		SorCsv.read(in, List.of("EanLocationCode", "FromDate", "ToDate", "EanLocationCodeNonActiveIndicator",
				"EanLocationCodeOnlyInternalIndicator", "EanLocationCodeRegionId"), row -> {
			LocalDate from = date(row.get("FromDate"));
			if (!valid(from, date(row.get("ToDate")), today)) {
				return;
			}
			Location location = new Location(row.get("EanLocationCode"),
					!"True".equals(row.get("EanLocationCodeNonActiveIndicator")),
					"True".equals(row.get("EanLocationCodeOnlyInternalIndicator")),
					row.get("EanLocationCodeRegionId"), from);
			locations.merge(location.ean(), location, (a, b) -> newer(a.fromDate(), b.fromDate()) ? a : b);
		});
	}

	private static void readEdiTypes(InputStream in, LocalDate today, Map<String, Set<EdiType>> receives) throws IOException {
		SorCsv.read(in, List.of("EanLocationCode", "EnvelopeType", "Direction", "FromDate", "ToDate"), row -> {
			if (!"I".equals(row.get("Direction")) || !valid(date(row.get("FromDate")), date(row.get("ToDate")), today)) {
				return;
			}
			EdiType type = ediType(row.get("EnvelopeType"));
			if (type != null) {
				receives.computeIfAbsent(row.get("EanLocationCode"), k -> EnumSet.noneOf(EdiType.class)).add(type);
			}
		});
	}

	private static void readUnits(InputStream in, LocalDate today, Map<String, Unit> units) throws IOException {
		SorCsv.read(in, List.of("SorId", "SorType", "EntityName", "EntityTypeName", "HealthInstitutionEntityName",
				"ProviderId", "EanLocationCode", "EanLocationCodeState", "PostalAddressStreetName",
				"PostalAddressStreetBuildingId", "PostalAddressPostCodeId", "PostalAddressDistrictName",
				"FromDate", "ToDate"), row -> {
			String state = row.get("EanLocationCodeState");
			if (row.get("EanLocationCode") == null || !("own".equals(state) || "inherited".equals(state))) {
				return;
			}
			LocalDate from = date(row.get("FromDate"));
			if (!valid(from, date(row.get("ToDate")), today)) {
				return;
			}
			Unit unit = new Unit(row.get("SorId"), row.get("SorType"), row.get("EntityName"), row.get("EntityTypeName"),
					row.get("HealthInstitutionEntityName"), row.get("ProviderId"), row.get("EanLocationCode"), state,
					row.get("PostalAddressStreetName"), row.get("PostalAddressStreetBuildingId"),
					row.get("PostalAddressPostCodeId"), row.get("PostalAddressDistrictName"), from);
			units.merge(unit.sorId(), unit, (a, b) -> newer(a.fromDate(), b.fromDate()) ? a : b);
		});
	}

	private static EdiType ediType(String envelopeType) {
		try {
			return envelopeType == null ? null : EdiType.valueOf(envelopeType);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	// ToDate er sidste gyldige dag: en række der slutter i går, efterfølges af en der starter i dag.
	static boolean valid(LocalDate from, LocalDate to, LocalDate today) {
		return (from == null || !from.isAfter(today)) && (to == null || !to.isBefore(today));
	}

	private static boolean newer(LocalDate a, LocalDate b) {
		return b == null || (a != null && a.isAfter(b));
	}

	private static LocalDate date(String value) {
		return value == null ? null : LocalDate.parse(value.substring(0, 10));
	}
}
