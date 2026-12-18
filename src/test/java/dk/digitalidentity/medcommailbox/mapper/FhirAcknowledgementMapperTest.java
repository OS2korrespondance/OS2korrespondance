package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.enums.EpisodeOfCareStatusCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import org.hl7.fhir.r4.model.DateTimeType;
import java.util.Date;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.MessageHeader;
import org.hl7.fhir.r4.model.OperationOutcome;
import org.hl7.fhir.r4.model.Organization;
import org.hl7.fhir.r4.model.Provenance;
import org.hl7.fhir.r4.model.Reference;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link FhirAcknowledgementMapper}.
 * <p>
 * Pure unit tests — no Spring context, no database, no S3.
 * FhirContext is expensive to create, so it is shared across all tests.
 */
class FhirAcknowledgementMapperTest {

	private static FhirAcknowledgementMapper ackMapper;
	private static FhirCareCommunicationMapper ccMapper;
	private static FhirContext fhirContext;

	@BeforeAll
	static void setUp() {
		fhirContext = FhirContext.forR4();
		ackMapper = new FhirAcknowledgementMapper(fhirContext);
		ccMapper = new FhirCareCommunicationMapper(fhirContext);
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Positive acknowledgement                                             ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void buildPositiveAcknowledgement_producesValidBundle() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);

		// Then - Bundle structure
		assertThat(ackBundle.getType()).isEqualTo(Bundle.BundleType.MESSAGE);
		assertThat(ackBundle.getTimestamp()).isNotNull();
		assertThat(ackBundle.getMeta().getProfile()).isNotEmpty();
	}

	@Test
	void buildPositiveAcknowledgement_containsExpectedResources() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);

		// Then
		assertThat(findResource(ackBundle, MessageHeader.class)).isNotNull();
		assertThat(findResources(ackBundle, Provenance.class)).hasSize(2);
		assertThat(findResources(ackBundle, Organization.class)).hasSize(2);
	}

	@Test
	void buildPositiveAcknowledgement_doesNotContainOperationOutcome() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);

		// Then
		assertThat(findResources(ackBundle, OperationOutcome.class)).isEmpty();
	}

	@Test
	void buildPositiveAcknowledgement_messageHeaderHasCorrectResponseCode() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);
		MessageHeader header = findResource(ackBundle, MessageHeader.class);

		// Then
		assertThat(header.getResponse().getCode()).isEqualTo(MessageHeader.ResponseType.OK);
		assertThat(header.getResponse().hasDetails()).isFalse();
	}

	@Test
	void buildPositiveAcknowledgement_messageHeaderHasCorrectEventCode() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);
		MessageHeader header = findResource(ackBundle, MessageHeader.class);

		// Then
		assertThat(header.getEventCoding().getCode()).isEqualTo("acknowledgement-message");
	}

	@Test
	void buildPositiveAcknowledgement_responseReferencesOriginalMessageHeaderId() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		MessageHeader originalHeader = findResource(originalBundle, MessageHeader.class);
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);
		MessageHeader ackHeader = findResource(ackBundle, MessageHeader.class);

		// Then
		assertThat(ackHeader.getResponse().getIdentifier()).isEqualTo(originalHeader.getId());
	}

	@Test
	void buildPositiveAcknowledgement_senderAndReceiverAreSwapped() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);
		List<Organization> orgs = findResources(ackBundle, Organization.class);

		// Then - ack sender is us (the acknowledging party)
		Organization ackSenderOrg = orgs.stream()
				.filter(o -> "5790000209354".equals(extractGln(o)))
				.findFirst().orElseThrow();
		assertThat(ackSenderOrg.getName()).isEqualTo("Plejecenter Herlev");

		// Then - ack receiver is the original sender
		Organization ackReceiverOrg = orgs.stream()
				.filter(o -> "5790001348120".equals(extractGln(o)))
				.findFirst().orElseThrow();
		assertThat(ackReceiverOrg.getName()).isEqualTo("Hjerteafdelingen");
	}

	@Test
	void buildPositiveAcknowledgement_provenanceHasCorrectActivityCodes() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);
		List<Provenance> provenances = findResources(ackBundle, Provenance.class);

		// Then - one provenance for original message, one for acknowledgement
		List<String> activityCodes = provenances.stream()
				.map(p -> p.getActivity().getCodingFirstRep().getCode())
				.toList();
		assertThat(activityCodes).contains("new-message", "acknowledgement");
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Negative acknowledgement (fatal-error)                               ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void buildNegativeAcknowledgement_hasCorrectResponseCode() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildNegativeAcknowledgement(originalBundle, sender, AcknowledgementErrorCode.DATATYPE_WRONG, "Ukendt patient");
		MessageHeader header = findResource(ackBundle, MessageHeader.class);

		// Then
		assertThat(header.getResponse().getCode()).isEqualTo(MessageHeader.ResponseType.FATALERROR);
	}

	@Test
	void buildNegativeAcknowledgement_containsOperationOutcome() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildNegativeAcknowledgement(originalBundle, sender, AcknowledgementErrorCode.DATATYPE_WRONG, "Ukendt patient");
		List<OperationOutcome> outcomes = findResources(ackBundle, OperationOutcome.class);

		// Then
		assertThat(outcomes).hasSize(1);
		OperationOutcome.OperationOutcomeIssueComponent issue = outcomes.getFirst().getIssueFirstRep();
		assertThat(issue.getSeverity()).isEqualTo(OperationOutcome.IssueSeverity.ERROR);
		// The reason lives in details — coding for the category, text for the exact error — because
		// that is where the profile binds the value set and where MedCom's own examples put it.
		assertThat(issue.getDetails().getText()).isEqualTo("Ukendt patient");
		assertThat(issue.getDetails().getCodingFirstRep().getCode())
				.isEqualTo(AcknowledgementErrorCode.DATATYPE_WRONG.getCode());
		assertThat(issue.getDetails().getCodingFirstRep().getSystem())
				.isEqualTo(AcknowledgementErrorCode.DATATYPE_WRONG.getSystem());
		assertThat(issue.getDetails().getCodingFirstRep().hasDisplay())
				.describedAs("display is validated against the CodeSystem, so we do not invent one")
				.isFalse();
	}

	@Test
	void buildNegativeAcknowledgement_messageHeaderReferencesOperationOutcome() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildNegativeAcknowledgement(originalBundle, sender, AcknowledgementErrorCode.DATATYPE_WRONG, "Ukendt patient");
		MessageHeader header = findResource(ackBundle, MessageHeader.class);
		OperationOutcome outcome = findResource(ackBundle, OperationOutcome.class);

		// Then
		assertThat(header.getResponse().hasDetails()).isTrue();
		assertThat(header.getResponse().getDetails().getReference())
				.isEqualTo("OperationOutcome/" + outcome.getIdElement().getIdPart());
	}

	/**
	 * Send protocol 3.3.x: the Provenance representing the acknowledged message must hold its own
	 * timestamps, not be updated. It used to be rebuilt with our clock, so the acknowledgement claimed
	 * the original message was sent in the moment we answered it.
	 */
	@Test
	void acknowledgement_keepsTheAcknowledgedMessagesOwnProvenanceTimestamps() {
		Bundle originalBundle = createOriginalBundle();
		Provenance sent = findResources(originalBundle, Provenance.class).getFirst();
		Date whenTheMessageWasSent = new Date(1_700_000_000_000L);
		sent.setOccurred(new DateTimeType(whenTheMessageWasSent));
		sent.setRecorded(whenTheMessageWasSent);

		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, createAckSender());

		String acknowledgedHeaderId = findResource(originalBundle, MessageHeader.class)
				.getIdElement().getIdPart();
		Provenance carriedOver = findResources(ackBundle, Provenance.class).stream()
				.filter(p -> p.getTargetFirstRep().getReference().endsWith(acknowledgedHeaderId))
				.findFirst()
				.orElseThrow(() -> new AssertionError("No Provenance for the acknowledged message"));

		assertThat(carriedOver.getRecorded()).isEqualTo(whenTheMessageWasSent);
		assertThat(((DateTimeType) carriedOver.getOccurred()).getValue()).isEqualTo(whenTheMessageWasSent);

		Provenance ownProvenance = findResources(ackBundle, Provenance.class).stream()
				.filter(p -> !p.getTargetFirstRep().getReference().endsWith(acknowledgedHeaderId))
				.findFirst()
				.orElseThrow();
		assertThat(ownProvenance.getRecorded())
				.describedAs("our own step is stamped now, not with the original's time")
				.isAfter(whenTheMessageWasSent);
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Transient error acknowledgement                                      ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void buildTransientErrorAcknowledgement_hasCorrectResponseCode() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildTransientErrorAcknowledgement(originalBundle, sender, AcknowledgementErrorCode.MAILBOX_OUT_OF_OPERATION, "Midlertidig fejl");
		MessageHeader header = findResource(ackBundle, MessageHeader.class);

		// Then
		assertThat(header.getResponse().getCode()).isEqualTo(MessageHeader.ResponseType.TRANSIENTERROR);
	}

	@Test
	void buildTransientErrorAcknowledgement_operationOutcomeHasWarningSeverity() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();

		// When
		Bundle ackBundle = ackMapper.buildTransientErrorAcknowledgement(originalBundle, sender, AcknowledgementErrorCode.MAILBOX_OUT_OF_OPERATION, "Midlertidig fejl");
		OperationOutcome outcome = findResource(ackBundle, OperationOutcome.class);

		// Then
		assertThat(outcome.getIssueFirstRep().getSeverity()).isEqualTo(OperationOutcome.IssueSeverity.WARNING);
		assertThat(outcome.getIssueFirstRep().getDetails().getText()).isEqualTo("Midlertidig fejl");
		assertThat(outcome.getIssueFirstRep().getDetails().getCodingFirstRep().getCode())
				.isEqualTo(AcknowledgementErrorCode.MAILBOX_OUT_OF_OPERATION.getCode());
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Parse incoming acknowledgement                                       ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void parseAcknowledgement_positiveAck_extractsCorrectResponseCode() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);

		// When
		FhirAcknowledgementMapper.IncomingAcknowledgement result = ackMapper.parseAcknowledgement(ackBundle);

		// Then
		assertThat(result.responseCode()).isEqualTo(MessageHeader.ResponseType.OK);
		assertThat(result.errorText()).isNull();
	}

	@Test
	void parseAcknowledgement_negativeAck_extractsErrorText() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();
		Bundle ackBundle = ackMapper.buildNegativeAcknowledgement(originalBundle, sender, AcknowledgementErrorCode.DATATYPE_WRONG, "Ugyldig CPR");

		// When
		FhirAcknowledgementMapper.IncomingAcknowledgement result = ackMapper.parseAcknowledgement(ackBundle);

		// Then
		assertThat(result.responseCode()).isEqualTo(MessageHeader.ResponseType.FATALERROR);
		assertThat(result.errorText()).isEqualTo("Ugyldig CPR");
	}

	@Test
	void parseAcknowledgement_extractsOriginalMessageHeaderId() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		MessageHeader originalHeader = findResource(originalBundle, MessageHeader.class);
		Sender sender = createAckSender();
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);

		// When
		FhirAcknowledgementMapper.IncomingAcknowledgement result = ackMapper.parseAcknowledgement(ackBundle);

		// Then
		assertThat(result.originalMessageHeaderId()).isEqualTo(originalHeader.getId());
	}

	@Test
	void parseAcknowledgement_extractsOrganizationIdentifiers() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);

		// When
		FhirAcknowledgementMapper.IncomingAcknowledgement result = ackMapper.parseAcknowledgement(ackBundle);

		// Then
		assertThat(result.senderEan()).isEqualTo("5790000209354");
		assertThat(result.receiverEan()).isEqualTo("5790001348120");
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Round-trip via XML serialization                                      ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void roundTrip_positiveAck_viaXmlSerialization() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);

		// When - serialize to XML and parse back
		String xml = fhirContext.newXmlParser().setPrettyPrint(true).encodeResourceToString(ackBundle);
		Bundle parsed = fhirContext.newXmlParser().parseResource(Bundle.class, xml);
		FhirAcknowledgementMapper.IncomingAcknowledgement result = ackMapper.parseAcknowledgement(parsed);

		// Then
		assertThat(result.responseCode()).isEqualTo(MessageHeader.ResponseType.OK);
		assertThat(result.senderEan()).isEqualTo("5790000209354");
	}

	@Test
	void roundTrip_negativeAck_viaXmlSerialization() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();
		Bundle ackBundle = ackMapper.buildNegativeAcknowledgement(originalBundle, sender, AcknowledgementErrorCode.DATATYPE_WRONG, "Fejl i besked");

		// When
		String xml = fhirContext.newXmlParser().setPrettyPrint(true).encodeResourceToString(ackBundle);
		Bundle parsed = fhirContext.newXmlParser().parseResource(Bundle.class, xml);
		FhirAcknowledgementMapper.IncomingAcknowledgement result = ackMapper.parseAcknowledgement(parsed);

		// Then
		assertThat(result.responseCode()).isEqualTo(MessageHeader.ResponseType.FATALERROR);
		assertThat(result.errorText()).isEqualTo("Fejl i besked");
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Detection helper                                                     ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void isAcknowledgement_returnsTrueForAckBundle() {
		// Given
		Bundle originalBundle = createOriginalBundle();
		Sender sender = createAckSender();
		Bundle ackBundle = ackMapper.buildPositiveAcknowledgement(originalBundle, sender);

		// Then
		assertThat(FhirAcknowledgementMapper.isAcknowledgement(ackBundle)).isTrue();
	}

	@Test
	void isAcknowledgement_returnsFalseForCareCommunicationBundle() {
		// Given
		Bundle ccBundle = createOriginalBundle();

		// Then
		assertThat(FhirAcknowledgementMapper.isAcknowledgement(ccBundle)).isFalse();
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Test data builders                                                   ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	/**
	 * Creates an original CareCommunication Bundle that the acknowledgement responds to.
	 */
	private static Bundle createOriginalBundle() {
		Mail mail = new Mail();
		mail.setSubject("Test besked");
		mail.setContent("Indhold til test af kvittering.");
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
		originalSender.setOrganisationName("Hjerteafdelingen");

		return ccMapper.fromMailToCareCommunication(mail, originalSender, Map.of());
	}

	/**
	 * Creates the Sender config for the acknowledging party (receiver of the original message).
	 */
	private static Sender createAckSender() {
		Sender sender = new Sender();
		sender.setEanIdentifier("5790000209354");
		sender.setIdentifier("265161000016000");
		sender.setIdentifierCode(IdentifierCode.lokationsnummer);
		sender.setOrganisationName("Plejecenter Herlev");
		return sender;
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Bundle navigation helpers                                            ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	/**
	 * The shape our own messages have: {@code urn:uuid:} in both the entry's fullUrl and the
	 * reference.
	 */
	@Test
	void findReceiverOrganization_resolvesUrnUuidReferences() {
		Bundle bundle = createOriginalBundle();

		Organization receiver = ackMapper.findReceiverOrganization(bundle).orElseThrow();

		assertThat(extractGln(receiver)).isEqualTo("5790000209354");
	}

	/**
	 * The shape MedCom's test bed sends: an absolute REST URL in the entry's fullUrl and the relative
	 * form in the reference. Resolution used to compare those two for string equality, so the
	 * receiver was never found — and the receive flow then sent no acknowledgement at all.
	 * <p>
	 * Serialised and re-parsed on purpose: parsing is what puts the fullUrl into the resource's id,
	 * so this reproduces what an incoming message actually looks like in memory.
	 */
	@Test
	void findReceiverOrganization_resolvesRelativeReferenceAgainstAbsoluteFullUrl() {
		Bundle bundle = ackMapper.parseBundle(ackMapper.toXml(createForeignStyleBundle()));

		Organization receiver = ackMapper.findReceiverOrganization(bundle).orElseThrow();

		assertThat(extractGln(receiver)).isEqualTo("5790002619861");
	}

	@Test
	void findReceiverOrganization_isEmptyWhenTheBundleLacksTheOrganization() {
		Bundle bundle = createForeignStyleBundle();
		bundle.getEntry().removeIf(entry -> entry.getResource() instanceof Organization);

		assertThat(ackMapper.findReceiverOrganization(bundle)).isEmpty();
	}

	/** A bundle addressed the way other systems address them. */
	private static Bundle createForeignStyleBundle() {
		String base = "https://spornpt.fast.dk/Interconnect-TYUI-OAUTH2/api/FHIR/R4/";

		Organization receiver = new Organization();
		receiver.setId("eat49uN7XAr2OpHa4rjs9qg3");
		receiver.addIdentifier(new Identifier().setSystem("https://www.gs1.org/gln").setValue("5790002619861"));
		receiver.addIdentifier(new Identifier().setSystem("urn:oid:1.2.208.176.1.1").setValue("1257551000016006"));

		MessageHeader header = new MessageHeader();
		header.setId("KpJThx1inrj2QnSONCN0cJmlCW9tTa");
		header.addDestination().setReceiver(new Reference("Organization/eat49uN7XAr2OpHa4rjs9qg3"));

		Bundle bundle = new Bundle();
		bundle.setType(Bundle.BundleType.MESSAGE);
		bundle.addEntry()
				.setFullUrl(base + "MessageHeader/KpJThx1inrj2QnSONCN0cJmlCW9tTa")
				.setResource(header);
		bundle.addEntry()
				.setFullUrl(base + "Organization/eat49uN7XAr2OpHa4rjs9qg3")
				.setResource(receiver);
		return bundle;
	}

	private static String extractGln(Organization org) {
		return org.getIdentifier().stream()
				.filter(id -> "https://www.gs1.org/gln".equals(id.getSystem()))
				.map(id -> id.getValue())
				.findFirst()
				.orElse(null);
	}

	@SuppressWarnings("unchecked")
	private static <T extends org.hl7.fhir.r4.model.Resource> T findResource(Bundle bundle, Class<T> type) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(type::isInstance)
				.map(r -> (T) r)
				.findFirst()
				.orElseThrow(() -> new AssertionError("Bundle does not contain " + type.getSimpleName()));
	}

	@SuppressWarnings("unchecked")
	private static <T extends org.hl7.fhir.r4.model.Resource> List<T> findResources(Bundle bundle, Class<T> type) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(type::isInstance)
				.map(r -> (T) r)
				.toList();
	}

}
