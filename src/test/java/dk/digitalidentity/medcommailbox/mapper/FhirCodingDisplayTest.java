package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.enums.EpisodeOfCareStatusCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import dk.digitalidentity.medcommailbox.service.FhirProfileValidationService;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Coding;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards every {@code Coding.display} we emit against the CodeSystem that defines the code.
 * <p>
 * {@code display} is optional, but when present it is validated against the CodeSystem — an invented
 * one is an error. And it is an error nothing else here catches: profile validation does not report
 * it, so two wrong displays ({@code new-message} filled in with the code itself,
 * {@code forward-message} missing "and potentially changed") shipped past the whole suite and were
 * caught only by MedCom's test bed, at the cost of two certification rounds.
 * <p>
 * Deliberately generic rather than a list of known codings: it walks whatever the mappers produce,
 * so a coding added later is covered without anyone remembering to come back here.
 */
class FhirCodingDisplayTest {

	private static FhirCareCommunicationMapper ccMapper;
	private static FhirAcknowledgementMapper ackMapper;
	private static FhirProfileValidationService validationService;
	private static FhirContext fhirContext;

	@BeforeAll
	static void setUp() {
		fhirContext = FhirContext.forR4();
		ccMapper = new FhirCareCommunicationMapper(fhirContext);
		ackMapper = new FhirAcknowledgementMapper(fhirContext);
		validationService = new FhirProfileValidationService(fhirContext);
	}

	@Test
	void everyDisplayWeEmitMatchesItsCodeSystem() {
		Map<String, String> wrong = new LinkedHashMap<>();
		int checked = 0;

		for (Map.Entry<String, Bundle> message : everyMessageWeProduce().entrySet()) {
			for (Coding coding : codingsIn(message.getValue())) {
				if (!coding.hasDisplay() || !coding.hasSystem() || !coding.hasCode()) {
					continue;
				}
				checked++;
				String defined = validationService.lookupDisplay(message.getValue(), coding.getSystem(), coding.getCode())
						.orElse(null);
				if (defined != null && !defined.equals(coding.getDisplay())) {
					wrong.put(message.getKey() + " → " + coding.getSystem() + "#" + coding.getCode(),
							"we send %s, the CodeSystem says %s".formatted(quote(coding.getDisplay()), quote(defined)));
				}
			}
		}

		// Without this the test would pass by inspecting nothing — which it did at first, because the
		// terser does not descend into Bundle.entry.resource on its own.
		assertThat(checked)
				.describedAs("the walk found no codings with a display, so it proved nothing")
				.isPositive();
		assertThat(wrong)
				.describedAs("displays that do not match their CodeSystem:%n%s", format(wrong))
				.isEmpty();
	}

	/**
	 * Sanity check on the lookup: if it silently returned nothing, the assertion above would pass no
	 * matter what we emit.
	 */
	@Test
	void theCodeSystemLookupActuallyResolves() {
		assertThat(validationService.lookupDisplay(
				ccMapper.fromMailToCareCommunication(basicMail(), sender(), Map.of()),
				"http://medcomfhir.dk/ig/terminology/CodeSystem/medcom-messaging-activityCodes", "new-message"))
				.contains("A new message has been sent");
	}

	/**
	 * Every Coding in a message. The terser walks one resource at a time; a Bundle's entries hold
	 * separate resources, so descend into them explicitly.
	 */
	private static List<Coding> codingsIn(Bundle bundle) {
		List<Coding> codings = new ArrayList<>();
		codings.addAll(fhirContext.newTerser().getAllPopulatedChildElementsOfType(bundle, Coding.class));
		bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Objects::nonNull)
				.forEach(resource -> codings.addAll(
						fhirContext.newTerser().getAllPopulatedChildElementsOfType(resource, Coding.class)));
		return codings;
	}

	// ── Helpers ─────────────────────────────────────────────────────────────

	/** Every kind of message the mappers can build, so the walk covers them all. */
	private static Map<String, Bundle> everyMessageWeProduce() {
		Bundle original = ccMapper.fromMailToCareCommunication(basicMail(), sender(), Map.of());

		Map<String, Bundle> messages = new LinkedHashMap<>();
		messages.put("careCommunication", original);
		messages.put("reply", ccMapper.fromMailToCareCommunicationReply(basicMail(), sender(), Map.of(), original));
		messages.put("forward",
				ccMapper.fromMailToCareCommunicationForward(basicMail(), sender(), Map.of(), original, Map.of()));
		messages.put("positiveAcknowledgement", ackMapper.buildPositiveAcknowledgement(original, sender()));

		for (AcknowledgementErrorCode errorCode : AcknowledgementErrorCode.values()) {
			messages.put("negativeAcknowledgement:" + errorCode,
					ackMapper.buildNegativeAcknowledgement(original, sender(), errorCode, "Fejlbeskrivelse"));
			messages.put("transientAcknowledgement:" + errorCode,
					ackMapper.buildTransientErrorAcknowledgement(original, sender(), errorCode, "Fejlbeskrivelse"));
		}
		return messages;
	}

	private static String quote(String value) {
		return value == null ? "nothing" : "'" + value + "'";
	}

	private static String format(Map<String, String> wrong) {
		if (wrong.isEmpty()) {
			return "(none)";
		}
		StringBuilder text = new StringBuilder();
		wrong.forEach((where, what) -> text.append("  ").append(where).append(": ").append(what).append('\n'));
		return text.toString();
	}

	// ── Test data ───────────────────────────────────────────────────────────

	private static Mail basicMail() {
		Mail mail = new Mail();
		mail.setSubject("Et emne");
		mail.setContent("Beskedtekst.");
		mail.setHighPriority(false);
		mail.setFolder(Folder.SENT);
		mail.setDraft(false);
		mail.setReferences(new ArrayList<>());
		mail.setAuthorName("Anna Larsen");
		mail.setAuthorRole(PractitionerRoleCode.SYGEPLEJERSKE);
		mail.setAuthorPhone("12345678");

		Patient patient = new Patient();
		patient.setCpr("2509479989");
		patient.setName("Bruno Elmer");
		patient.setAlternativeIdentifier(false);
		patient.setEpisodeOfCareStatusCode(EpisodeOfCareStatusCode.inaktiv);
		mail.setPatient(patient);

		Recipient recipient = new Recipient();
		recipient.setEanIdentifier("5790001348120");
		recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
		recipient.setIdentifier("953741000016009");
		recipient.setShortOrganisationName("Plejecenter Herlev");
		recipient.setFullOrganisationName("Plejecenter Herlev");
		mail.setRecipient(recipient);
		return mail;
	}

	private static Sender sender() {
		Sender sender = new Sender();
		sender.setEanIdentifier("5790000209354");
		sender.setIdentifierCode(IdentifierCode.lokationsnummer);
		sender.setIdentifier("265161000016000");
		sender.setOrganisationName("Hjerteafdelingen");
		return sender;
	}

}
