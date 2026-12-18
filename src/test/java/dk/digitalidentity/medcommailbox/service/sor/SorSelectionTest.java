package dk.digitalidentity.medcommailbox.service.sor;

import dk.digitalidentity.medcommailbox.model.entity.SorUnit;
import dk.digitalidentity.medcommailbox.service.sor.SorSelection.SorRecipient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class SorSelectionTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 24);

	// {123} bliver til SOR's "=""123""", og filerne får BOM og CRLF som de rigtige.
	private static final String LOCATIONS = """
			EanLocationCode;FromDate;ToDate;EanLocationCodeRegionName;EanLocationCodeRegionId;EanLocationCodeNonActiveIndicator;EanLocationCodeOnlyInternalIndicator
			{5790000000001};2020-01-01 00:00:00;;Region Midtjylland;{1082};False;False
			{5790000000002};2020-01-01 00:00:00;;Region Midtjylland;{1082};False;False
			{5790000000003};2020-01-01 00:00:00;2026-11-23 00:00:00;Region Midtjylland;{1082};False;False
			{5790000000004};2020-01-01 00:00:00;;Region Midtjylland;{1082};False;True
			{5790000000005};2020-01-01 00:00:00;2026-11-24 00:00:00;Region Midtjylland;{1082};False;False
			{5790000000006};2020-01-01 00:00:00;;Region Midtjylland;{1082};False;False
			""";

	private static final String EDI_TYPES = """
			EanLocationCode;EdiId;FromDate;ToDate;UpdatedAt;EdifactName;EnvelopeType;EdifactVersion;Direction
			{5790000000001};{18};2020-01-01 00:00:00;;;Korrespondancebrev;DIS91;D9134L;I
			{5790000000001};{104};2020-01-01 00:00:00;;;Binær dokumenttransport;BIN01;B0131X;I
			{5790000000002};{17};2020-01-01 00:00:00;;;Korrespondancebrev;DIS91;D9134L;U
			{5790000000003};{18};2020-01-01 00:00:00;;;Korrespondancebrev;DIS91;D9134L;I
			{5790000000004};{126};2020-01-01 00:00:00;;;ClinicalEmail;XDIS91;XD9134L;I
			{5790000000005};{215};2020-01-01 00:00:00;;;CareCommunication;FDIS91;5.0;I
			{5790000000006};{126};2020-01-01 00:00:00;;;ClinicalEmail;XDIS91;XD9134L;I
			""";

	private static final String ENTITIES = """
			SorId;SorType;EntityName;EntityTypeName;HealthInstitutionEntityName;ProviderId;EanLocationCodeState;EanLocationCode;PostalAddressStreetName;PostalAddressStreetBuildingId;PostalAddressPostCodeId;PostalAddressDistrictName;FromDate;ToDate
			{101};SI;Lægehuset;almen lægepraksis;Lægehuset;;own;{5790000000001};Gaden;1;8000;Aarhus C;2020-01-01 00:00:00;
			{102};SI;Sender kun;klinisk enhed;;;own;{5790000000002};;;;;2020-01-01 00:00:00;
			{103};SI;Lukket;klinisk enhed;;;own;{5790000000003};;;;;2020-01-01 00:00:00;
			{104};SI;Intern;klinisk enhed;;;own;{5790000000004};;;;;2020-01-01 00:00:00;
			{105};SI;Sidste dag;klinisk enhed;;;own;{5790000000005};;;;;2020-01-01 00:00:00;
			{106};IE;Selskab ApS;privat;;;own;{5790000000006};;;;;2020-01-01 00:00:00;
			{107};SI;Klinikken;fodterapeutklinik;Klinikken;;inherited;{5790000000006};Vejen;2;8200;Aarhus N;2020-01-01 00:00:00;
			{108};OE;Fodterapeut;fodterapeutklinik;Klinikken;{12345};inherited;{5790000000006};;;;;2020-01-01 00:00:00;
			""";

	private static SorSelection.Result result;
	private static Map<String, SorRecipient> byEan;

	@BeforeAll
	static void select() throws IOException {
		result = SorSelection.select(SorExtract.read(zip(), TODAY));
		byEan = result.recipients().stream().collect(Collectors.toMap(SorRecipient::ean, r -> r));
	}

	@Test
	void onlyNumbersThatReceiveCorrespondenceAndAreOpenAndExternalAreSelectable() {
		assertThat(byEan.keySet()).containsExactlyInAnyOrder(
				"5790000000001",  // modtager DIS91
				"5790000000005",  // ToDate er sidste gyldige dag
				"5790000000006"); // XDIS91 på et selskab
		// 002 kan kun sende, 003 lukkede i går, 004 er kun internt.
	}

	@Test
	void companyOwnedNumberIsShownAsTheClinicThatInheritsIt() {
		SorRecipient clinic = byEan.get("5790000000006");

		assertThat(clinic.name()).isEqualTo("Klinikken");
		assertThat(clinic.sorCode()).isEqualTo("107");
		assertThat(result.units()).extracting(SorUnit::getSorId).contains("106", "107", "108");
	}

	@Test
	void attachmentsFollowTheBinaryTypes() {
		assertThat(byEan.get("5790000000001").canReceiveAttachments()).isTrue();  // BIN01
		assertThat(byEan.get("5790000000006").canReceiveAttachments()).isFalse(); // kun XDIS91
	}

	private static String asSor(String fixture) {
		return "\uFEFF" + fixture.replaceAll("\\{(\\d+)}", "\"=\"\"$1\"\"\"").replace("\n", "\r\n");
	}

	private static ByteArrayInputStream zip() throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
			for (Map.Entry<String, String> file : Map.of(
					SorExtract.LOCATIONS, LOCATIONS,
					SorExtract.EDI_TYPES, EDI_TYPES,
					SorExtract.ENTITIES, ENTITIES).entrySet()) {
				zip.putNextEntry(new ZipEntry(file.getKey()));
				zip.write(asSor(file.getValue()).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		}
		return new ByteArrayInputStream(bytes.toByteArray());
	}
}
