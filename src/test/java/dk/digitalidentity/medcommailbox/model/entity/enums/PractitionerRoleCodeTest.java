package dk.digitalidentity.medcommailbox.model.entity.enums;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.hl7.fhir.utilities.npm.NpmPackage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class PractitionerRoleCodeTest {

	private static NpmPackage terminology;

	@BeforeAll
	static void loadTerminology() throws IOException {
		try (InputStream in = PractitionerRoleCodeTest.class.getResourceAsStream("/fhir-packages/medcom.fhir.dk.terminology-2.0.1.tgz")) {
			terminology = NpmPackage.fromPackage(in);
		}
	}

	/** Receive 3.1.3.4: en rollekode vi ikke kender, vises slet ikke ved afsnittet. */
	@Test
	void knowsEveryRoleInMedComsTerminology() throws Exception {
		List<String> codes = new ArrayList<>();
		for (String file : List.of("CodeSystem-medcom-core-PractitionerRolesSKSadministrativ.json",
				"CodeSystem-medcom-core-PractitionerRolesAutorisationsregistret.json")) {
			for (JsonNode concept : load(file).path("concept")) {
				codes.add(concept.path("code").asText());
			}
		}

		assertThat(codes).isNotEmpty();
		assertThat(codes).filteredOn(code -> PractitionerRoleCode.fromCode(code) == null).isEmpty();
	}

	/** Vi sender kun koden, så en rolle uden for ValueSet'et kan stå tom hos modtageren. */
	@Test
	void offersExactlyTheValueSetsRolesWhenSending() throws Exception {
		Set<PractitionerRoleCode> valueSet = new HashSet<>();
		for (JsonNode include : load("ValueSet-medcom-core-PractitionerRoles.json").path("compose").path("include")) {
			for (JsonNode concept : include.path("concept")) {
				Optional.ofNullable(PractitionerRoleCode.fromCode(concept.path("code").asText())).ifPresent(valueSet::add);
			}
		}

		assertThat(PractitionerRoleCode.selectable()).containsExactlyInAnyOrderElementsOf(valueSet);
	}

	private static JsonNode load(String file) throws IOException {
		try (InputStream in = terminology.loadResource(file)) {
			return new ObjectMapper().readTree(in);
		}
	}
}
