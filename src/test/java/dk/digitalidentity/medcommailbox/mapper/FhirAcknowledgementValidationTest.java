package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.enums.EpisodeOfCareStatusCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.service.FhirProfileValidationService;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.OperationOutcome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validates generated FHIR Acknowledgement Bundles against the MedCom Acknowledgement v2.0.3
 * StructureDefinitions.
 * <p>
 * Validation runs through {@link FhirProfileValidationService} against the package versions
 * Acknowledgement 2.0.3 is built on. The application never validates its own acknowledgements, so
 * this test is what holds them to the profile.
 * <p>
 * Nothing is suppressed: every error and fatal counts. An earlier version of these tests filtered
 * out four message ids as "known validator limitations"; they were symptoms of the versioned
 * canonical URL lookup that {@link VersionTolerantValidationSupportChain} fixes, and suppressing
 * them hid real profile violations.
 */
class FhirAcknowledgementValidationTest {

	private static FhirAcknowledgementMapper ackMapper;
	private static FhirCareCommunicationMapper ccMapper;
	private static FhirProfileValidationService validationService;

	@BeforeAll
	static void setUp() {
		FhirContext fhirContext = FhirContext.forR4();
		ackMapper = new FhirAcknowledgementMapper(fhirContext);
		ccMapper = new FhirCareCommunicationMapper(fhirContext);
		validationService = new FhirProfileValidationService(fhirContext);
	}

	@Test
	void positiveAcknowledgement_validatesAgainstMedComProfile() {
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(createOriginalBundle(), createAckSender());

		assertErrorFree(ackBundle);
	}

	@Test
	void negativeAcknowledgement_validatesAgainstMedComProfile() {
		Bundle ackBundle = ackMapper.buildNegativeAcknowledgement(createOriginalBundle(), createAckSender(),
				AcknowledgementErrorCode.VALUESET_VALUE_UNKNOWN, "Ukendt patient");

		assertErrorFree(ackBundle);
	}

	@Test
	void transientErrorAcknowledgement_validatesAgainstMedComProfile() {
		Bundle ackBundle = ackMapper.buildTransientErrorAcknowledgement(createOriginalBundle(), createAckSender(),
				AcknowledgementErrorCode.MAILBOX_OUT_OF_OPERATION, "Midlertidig fejl");

		assertErrorFree(ackBundle);
	}

	/** Every code we can emit has to produce a conformant acknowledgement. */
	@Test
	void everyErrorCode_validatesAgainstMedComProfile() {
		for (AcknowledgementErrorCode errorCode : AcknowledgementErrorCode.values()) {
			Bundle ackBundle = ackMapper.buildNegativeAcknowledgement(createOriginalBundle(), createAckSender(),
					errorCode, "Præcis fejlbeskrivelse");

			assertThat(validationService.findErrors(ackBundle))
					.describedAs("Validation errors for %s", errorCode)
					.isEmpty();
		}
	}

	/** Testbedet afviser HL7's fejlkoder, fordi Acknowledgement bygger på terminology 1.4.0 — det skal vi også. */
	@Test
	void acknowledgementIsValidatedAgainstTheTerminologyItIsBuiltOn() {
		Bundle ackBundle = ackMapper.buildNegativeAcknowledgement(createOriginalBundle(), createAckSender(),
				AcknowledgementErrorCode.DATATYPE_WRONG, "Ugyldig besked");
		ackBundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(OperationOutcome.class::isInstance)
				.map(OperationOutcome.class::cast)
				.findFirst()
				.orElseThrow()
				.getIssueFirstRep().getDetails().getCodingFirstRep()
				.setSystem("http://terminology.hl7.org/CodeSystem/operation-outcome")
				.setCode("MSG_BAD_SYNTAX");

		assertThat(validationService.findErrors(ackBundle))
				.anyMatch(error -> error.contains("medcom-acknowledgement-issue-details|1.4.0"));
	}

	// ── Helpers ─────────────────────────────────────────────────────────────

	private static void assertErrorFree(Bundle bundle) {
		List<String> errors = validationService.findErrors(bundle);
		assertThat(errors)
				.describedAs("Validation errors:%n%s", String.join("\n", errors))
				.isEmpty();
	}

	// ── Test data ───────────────────────────────────────────────────────────

	private static Bundle createOriginalBundle() {
		Mail mail = new Mail();
		mail.setSubject("Test besked");
		mail.setContent("Indhold til validering af kvittering.");
		mail.setHighPriority(false);
		mail.setFolder(Folder.SENT);
		mail.setDraft(false);
		mail.setReferences(new ArrayList<>());

		Patient patient = new Patient();
		patient.setCpr("2509479989");
		patient.setName("Bruno Elmer");
		patient.setAlternativeIdentifier(false);
		patient.setEpisodeOfCareStatusCode(EpisodeOfCareStatusCode.inaktiv);
		mail.setPatient(patient);

		Recipient recipient = new Recipient();
		recipient.setEanIdentifier("5790000209354");
		recipient.setIdentifier("265161000016000");
		recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
		recipient.setShortOrganisationName("Plejecenter Herlev");
		recipient.setFullOrganisationName("Plejecenter Herlev");
		mail.setRecipient(recipient);

		Sender originalSender = new Sender();
		originalSender.setEanIdentifier("5790001348120");
		originalSender.setIdentifier("953741000016009");
		originalSender.setIdentifierCode(IdentifierCode.lokationsnummer);
		originalSender.setOrganisationName("Hjerteafdelingen paa Herlev og Gentofte hospital");

		return ccMapper.fromMailToCareCommunication(mail, originalSender, Map.of());
	}

	private static Sender createAckSender() {
		Sender sender = new Sender();
		sender.setEanIdentifier("5790000209354");
		sender.setIdentifier("265161000016000");
		sender.setIdentifierCode(IdentifierCode.lokationsnummer);
		sender.setOrganisationName("Plejecenter Herlev");
		return sender;
	}

}
