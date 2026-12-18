package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.support.IValidationSupport;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.enums.CareCommunicationCategory;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReferenceType;
import dk.digitalidentity.medcommailbox.service.FhirProfileValidationService;
import org.assertj.core.api.SoftAssertions;
import org.hl7.fhir.r4.model.Address;
import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.Base64BinaryType;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.ContactPoint;
import org.hl7.fhir.r4.model.DomainResource;
import org.hl7.fhir.r4.model.ElementDefinition;
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.HumanName;
import org.hl7.fhir.r4.model.IdType;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Organization;
import org.hl7.fhir.r4.model.PrimitiveType;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.StringType;
import org.hl7.fhir.r4.model.StructureDefinition;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Send 3.4.1.14: hvert element profilerne markerer {@code SHALL:in-narrative}, står i narrative — et bilags indhold gør ikke. */
class FhirNarrativeTest {

	private static final String OBLIGATION = "http://hl7.org/fhir/StructureDefinition/obligation";
	private static final FhirContext FHIR = FhirContext.forR4Cached();
	private static final FhirCareCommunicationMapper CARE_COMMUNICATION = new FhirCareCommunicationMapper(FHIR);
	private static final FhirAcknowledgementMapper ACKNOWLEDGEMENT = new FhirAcknowledgementMapper(FHIR);

	private static final FhirProfileValidationService PROFILES = new FhirProfileValidationService(FHIR);

	static Stream<Arguments> beskeder() throws IOException {
		Bundle modtaget = CARE_COMMUNICATION.parseBundle(new String(FhirNarrativeTest.class.getResourceAsStream(
				"/fixtures/carecommunication-receive/svar-paa-besked.xml").readAllBytes(), StandardCharsets.UTF_8));
		// En videreført ressource uden narrative får vores.
		var patient = CARE_COMMUNICATION.findResource(modtaget, org.hl7.fhir.r4.model.Patient.class);
		patient.setText(null);
		patient.addTelecom(new ContactPoint().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue("87654321"));
		patient.addAddress(new Address().addLine("Testvej 1").setPostalCode("9999").setCity("Testby"));
		// Svaret sætter Communication.encounter efter Communication er bygget.
		modtaget.addEntry().setResource(encounter(patient, CARE_COMMUNICATION.findResource(modtaget, Organization.class)));
		Set<String> afsendersNarrative = modtaget.getEntry().stream()
				.map(entry -> (DomainResource) entry.getResource())
				.filter(DomainResource::hasText)
				.map(AbstractFhirMapper::logicalId)
				.collect(Collectors.toSet());
		return Stream.of(
				Arguments.of("ny besked", CARE_COMMUNICATION.fromMailToCareCommunication(mail(), sender(),
						Map.of("bilag", "bilagets indhold".getBytes(StandardCharsets.UTF_8))), Set.of(), true),
				Arguments.of("svar", CARE_COMMUNICATION.fromMailToCareCommunicationReply(mail(), sender(), Map.of(), modtaget),
						afsendersNarrative, true),
				// Acknowledgements profiler markerer intet in-narrative.
				Arguments.of("kvittering", ACKNOWLEDGEMENT.buildPositiveAcknowledgement(modtaget, sender()), Set.of(), false));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("beskeder")
	void narrativeCarriesEveryObligedElement(String besked, Bundle bundle, Set<String> afsendersNarrative, boolean forpligtet) {
		IValidationSupport ig = PROFILES.validationSupportFor(bundle);
		SoftAssertions softly = new SoftAssertions();
		for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
			DomainResource resource = (DomainResource) entry.getResource();
			if (afsendersNarrative.contains(AbstractFhirMapper.logicalId(resource))) {
				continue;
			}
			String narrative = withoutWhitespace(resource.getText().getDiv().allText());
			int forpligtelser = 0;
			for (var canonical : resource.getMeta().getProfile()) {
				StructureDefinition profile = (StructureDefinition) ig.fetchStructureDefinition(canonical.getValue());
				assertThat(profile).as(canonical.getValue()).isNotNull();
				for (ElementDefinition element : obligations(profile)) {
					forpligtelser++;
					values(resource, element, profile).forEach(value -> softly.assertThat(narrative)
							.as(element.getId()).contains(withoutWhitespace(value)));
				}
			}
			if (forpligtet) {
				softly.assertThat(forpligtelser).as(resource.fhirType() + ": ingen SHALL:in-narrative").isPositive();
			}
			FHIR.newTerser().getAllPopulatedChildElementsOfType(resource, Base64BinaryType.class)
					.forEach(data -> softly.assertThat(narrative).as(resource.fhirType() + ": bilagets indhold")
							.doesNotContain(data.getValueAsString()));
		}
		softly.assertAll();
	}

	private static List<ElementDefinition> obligations(StructureDefinition profile) {
		return profile.getSnapshot().getElement().stream()
				.filter(element -> element.getExtensionsByUrl(OBLIGATION).stream()
						.flatMap(obligation -> obligation.getExtensionsByUrl("code").stream())
						.anyMatch(code -> "SHALL:in-narrative".equals(code.getValue().primitiveValue())))
				.toList();
	}

	/** Følger elementets id; et extension-udsnit vælges på url, andre udsnit gælder alle forekomster. */
	private static List<String> values(DomainResource resource, ElementDefinition element, StructureDefinition profile) {
		String[] trin = element.getId().split("\\.");
		List<Base> noder = List.of(resource);
		String sti = trin[0];
		for (int i = 1; i < trin.length; i++) {
			sti += "." + trin[i];
			String[] navnOgUdsnit = trin[i].split(":", 2);
			String navn = navnOgUdsnit[0].replace("[x]", "");
			List<Base> næste = noder.stream()
					.flatMap(node -> Stream.ofNullable(node.listChildrenByName(navn, false)).flatMap(Arrays::stream))
					.toList();
			if (navn.equals("extension") && navnOgUdsnit.length == 2) {
				String url = extensionUrl(profile, sti);
				næste = næste.stream().filter(extension -> url.equals(((Extension) extension).getUrl())).toList();
			}
			noder = næste;
		}
		// Et typeudsnit som payload:string.content[x] gælder kun sin egen type.
		Set<String> typer = element.getType().stream().map(ElementDefinition.TypeRefComponent::getCode).collect(Collectors.toSet());
		boolean valgfriType = trin[trin.length - 1].contains("[x]");
		return noder.stream()
				.filter(node -> !valgfriType || typer.contains(node.fhirType()))
				.flatMap(FhirNarrativeTest::text)
				.filter(Objects::nonNull)
				.toList();
	}

	private static String extensionUrl(StructureDefinition profile, String elementId) {
		ElementDefinition extension = profile.getSnapshot().getElement().stream()
				.filter(element -> element.getId().equals(elementId))
				.findFirst().orElseThrow();
		return extension.getTypeFirstRep().getProfile().getFirst().getValue().split("\\|")[0];
	}

	private static Stream<String> text(Base value) {
		return switch (value) {
			case IdType id -> Stream.of(id.getIdPart());
			case PrimitiveType<?> primitive -> Stream.of(primitive.getValueAsString());
			case Reference reference -> Stream.of(reference.getReference(),
					reference.hasIdentifier() ? reference.getIdentifier().getValue() : null);
			case Coding coding -> Stream.of(coding.getCode());
			case Identifier identifier -> Stream.of(identifier.getValue());
			case HumanName name -> Stream.concat(name.getGiven().stream().map(StringType::getValue), Stream.of(name.getFamily()));
			case ContactPoint contact -> Stream.of(contact.getValue());
			case Extension extension -> text(extension.getValue());
			default -> throw new IllegalStateException("Ingen tekstform for " + value.fhirType());
		};
	}

	private static String withoutWhitespace(String text) {
		return text.replaceAll("\\s", "");
	}

	private static Encounter encounter(Resource patient, Resource serviceProvider) {
		Encounter encounter = new Encounter()
				.setStatus(Encounter.EncounterStatus.INPROGRESS)
				.setClass_(new Coding("http://terminology.hl7.org/CodeSystem/v3-ActCode", "AMB", null))
				.setSubject(new Reference("Patient/" + AbstractFhirMapper.logicalId(patient)))
				.addEpisodeOfCare(new Reference().setIdentifier(new Identifier()
						.setSystem("https://www.esundhed.dk/Registre/Landspatientregisteret").setValue("forloebsnummer")))
				.setServiceProvider(new Reference("Organization/" + AbstractFhirMapper.logicalId(serviceProvider)));
		encounter.setId("forloeb");
		encounter.getMeta().addProfile("http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-encounter");
		return encounter;
	}

	private static Mail mail() {
		Mail mail = new Mail();
		mail.setSubject("Emne");
		mail.setContent("Vi mangler en prøve");
		mail.setCategory(CareCommunicationCategory.REGARDING_REFERRAL);
		mail.setHighPriority(true);
		mail.setSent(LocalDateTime.now());
		mail.setAuthorName("Test Behandler");
		mail.setAuthorPhone("12345678");

		Patient patient = new Patient();
		patient.setName("Test Testesen");
		patient.setCpr("2509479989");
		mail.setPatient(patient);

		Recipient recipient = new Recipient();
		recipient.setEanIdentifier("5790001353308");
		recipient.setIdentifier("330461000016004");
		recipient.setIdentifierCode(IdentifierCode.sorkode);
		recipient.setFullOrganisationName("Modtager");
		mail.setRecipient(recipient);

		var fil = new dk.digitalidentity.medcommailbox.model.entity.Reference();
		fil.setReferenceType(ReferenceType.BIN);
		fil.setObjectIdentifier("bilag");
		fil.setFilename("bilag.pdf");
		var link = new dk.digitalidentity.medcommailbox.model.entity.Reference();
		link.setReferenceType(ReferenceType.URL);
		link.setReferenceUrl("https://example.org/dokument");
		link.setReferenceDescription("Dokument");
		mail.setReferences(new ArrayList<>(List.of(fil, link)));
		return mail;
	}

	private static Sender sender() {
		Sender sender = new Sender();
		sender.setEanIdentifier("5790000121441");
		sender.setIdentifier("441211000016000");
		sender.setIdentifierCode(IdentifierCode.sorkode);
		sender.setOrganisationName("Afsender");
		return sender;
	}
}
