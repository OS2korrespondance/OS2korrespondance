package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MailPayload;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import dk.digitalidentity.medcommailbox.model.entity.enums.CareCommunicationCategory;
import dk.digitalidentity.medcommailbox.model.entity.enums.EpisodeOfCareStatusCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReferenceType;
import org.hl7.fhir.r4.model.Attachment;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Communication;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.MessageHeader;
import org.hl7.fhir.r4.model.Organization;
import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.PractitionerRole;
import org.hl7.fhir.r4.model.Provenance;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link FhirCareCommunicationMapper}.
 * <p>
 * These are pure unit tests — no Spring context, no database, no S3.
 * FhirContext is expensive to create, so it is shared across all tests.
 */
class FhirCareCommunicationMapperTest {

	private static FhirContext fhirContext;
	private static FhirCareCommunicationMapper mapper;

	@BeforeAll
	static void setUp() {
		fhirContext = FhirContext.forR4();
		mapper = new FhirCareCommunicationMapper(fhirContext);
	}

	private static Bundle medcomDuplicateFirst() throws Exception {
		return medcomFixture("duplicate-first.json");
	}

	private static Bundle medcomFixture(String navn) throws Exception {
		String json = new String(FhirCareCommunicationMapperTest.class.getResourceAsStream(
				"/fixtures/carecommunication-receive/" + navn).readAllBytes(), StandardCharsets.UTF_8);
		return (Bundle) FhirContext.forR4().newJsonParser().parseResource(json);
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Normal message without attachments                                   ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void fromMailToCareCommunication_normalMessage_producesValidBundle() {
		// Given
		Mail mail = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());

		// Then - Bundle structure
		assertThat(bundle.getType()).isEqualTo(Bundle.BundleType.MESSAGE);
		assertThat(bundle.getTimestamp()).isNotNull();
		assertThat(bundle.getMeta().getProfile()).isNotEmpty();

		// Then - contains expected resource types
		assertThat(findResource(bundle, MessageHeader.class)).isNotNull();
		assertThat(findResource(bundle, Communication.class)).isNotNull();
		assertThat(findResource(bundle, org.hl7.fhir.r4.model.Patient.class)).isNotNull();
		assertThat(findResource(bundle, Provenance.class)).isNotNull();
		assertThat(findResources(bundle, Organization.class)).hasSize(2);
	}

	@Test
	void fromMailToCareCommunication_normalMessage_communicationHasCorrectContent() {
		// Given
		Mail mail = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		Communication comm = findResource(bundle, Communication.class);

		// Then
		assertThat(comm.getStatus()).isEqualTo(Communication.CommunicationStatus.UNKNOWN);
		assertThat(comm.getIdentifier()).hasSize(1);
		assertThat(comm.getIdentifierFirstRep().getValue()).startsWith("urn:uuid:");
		assertThat(comm.getCategoryFirstRep().getCodingFirstRep().getCode()).isEqualTo("other");
		assertThat(comm.getTopic().getText()).isEqualTo("Et emne");
		assertThat(comm.hasPriority()).isFalse();

		// Payload - only one text payload, no attachments
		assertThat(comm.getPayload()).hasSize(1);
		assertThat(comm.getPayload().get(0).hasContentStringType()).isTrue();
		assertThat(comm.getPayload().get(0).getContentStringType().getValue()).contains("Lorem ipsum");
	}

	@Test
	void fromMailToCareCommunication_normalMessage_patientIsMappedCorrectly() {
		// Given
		Mail mail = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		org.hl7.fhir.r4.model.Patient patient = findResource(bundle, org.hl7.fhir.r4.model.Patient.class);

		// Then
		assertThat(patient.getIdentifierFirstRep().getSystem()).isEqualTo("urn:oid:1.2.208.176.1.2");
		assertThat(patient.getIdentifierFirstRep().getValue()).isEqualTo("1111111118");
		assertThat(patient.getNameFirstRep().getFamily()).isEqualTo("navn");
		assertThat(patient.getNameFirstRep().getGiven().get(0).getValue()).isEqualTo("Et");
	}

	@Test
	void fromMailToCareCommunication_normalMessage_organizationsAreMappedCorrectly() {
		// Given
		Mail mail = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		List<Organization> orgs = findResources(bundle, Organization.class);

		// Then - receiver org
		Organization receiverOrg = orgs.stream()
				.filter(o -> "En modtager".equals(o.getName()))
				.findFirst().orElseThrow();
		assertThat(receiverOrg.getIdentifier()).extracting("value")
				.contains("222222222", "22222222");

		// Then - sender org
		Organization senderOrg = orgs.stream()
				.filter(o -> "En afsender".equals(o.getName()))
				.findFirst().orElseThrow();
		assertThat(senderOrg.getIdentifier()).extracting("value")
				.contains("123456789", "987654321");
	}

	@Test
	void fromMailToCareCommunication_normalMessage_messageHeaderHasCorrectStructure() {
		// Given
		Mail mail = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		MessageHeader header = findResource(bundle, MessageHeader.class);

		// Then
		assertThat(header.getEventCoding().getCode()).isEqualTo("care-communication-message");
		assertThat(header.getDestination()).hasSize(1);
		assertThat(header.getDestinationFirstRep().getEndpoint()).contains("22222222");
		assertThat(header.getSource().getEndpoint()).contains("987654321");
		assertThat(header.getFocus()).hasSize(1);
		assertThat(header.getDefinition()).contains("MedComCareCommunicationMessageDefinition|5.0");
	}

	@Test
	void fromMailToCareCommunication_normalMessage_provenanceHasNewMessageActivity() {
		// Given
		Mail mail = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		Provenance provenance = findResource(bundle, Provenance.class);

		// Then
		assertThat(provenance.getActivity().getCodingFirstRep().getCode()).isEqualTo("new-message");
		assertThat(provenance.getAgent()).hasSize(1);
		assertThat(provenance.getTarget()).hasSize(1);
		assertThat(provenance.getRecorded()).isNotNull();
	}

	@Test
	void fromMailToCareCommunication_normalMessage_serializesToValidXml() {
		// Given
		Mail mail = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		String xml = mapper.toXml(bundle);

		// Then - basic structure checks on XML
		assertThat(xml).contains("<Bundle");
		assertThat(xml).contains("care-communication-message");
		assertThat(xml).contains("1111111118");
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Message with attachments                                             ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void fromMailToCareCommunication_withAttachments_includesAttachmentPayloads() {
		// Given
		Mail mail = createMailWithAttachments();
		Sender sender = createSender();
		Map<String, byte[]> attachmentData = Map.of(
				"attach-1", "PDF-content".getBytes(StandardCharsets.UTF_8),
				"attach-2", "PNG-content".getBytes(StandardCharsets.UTF_8)
		);

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, attachmentData);
		Communication comm = findResource(bundle, Communication.class);

		// Then - 1 text payload + 2 attachment payloads
		assertThat(comm.getPayload()).hasSize(3);

		long attachmentCount = comm.getPayload().stream()
				.filter(Communication.CommunicationPayloadComponent::hasContentAttachment)
				.count();
		assertThat(attachmentCount).isEqualTo(2);
	}

	@Test
	void fromMailToCareCommunication_withAttachments_attachmentHasCorrectMetadata() {
		// Given
		Mail mail = createMailWithAttachments();
		Sender sender = createSender();
		Map<String, byte[]> attachmentData = Map.of(
				"attach-1", "PDF-content".getBytes(StandardCharsets.UTF_8),
				"attach-2", "PNG-content".getBytes(StandardCharsets.UTF_8)
		);

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, attachmentData);
		Communication comm = findResource(bundle, Communication.class);

		// Then - find PDF attachment
		Communication.CommunicationPayloadComponent pdfPayload = comm.getPayload().stream()
				.filter(p -> p.hasContentAttachment()
						&& "application/pdf".equals(p.getContentAttachment().getContentType()))
				.findFirst().orElseThrow();

		Attachment pdfAttachment = pdfPayload.getContentAttachment();
		assertThat(pdfAttachment.getTitle()).isEqualTo("dokument");
		assertThat(pdfAttachment.getData()).isEqualTo("PDF-content".getBytes(StandardCharsets.UTF_8));
		// Send 3.3.2.10: filens oprettelse og bilagets forfatter kender vi ikke; dato og identifikator er 1..1.
		assertThat(pdfAttachment.hasCreation()).isFalse();
		assertThat(pdfPayload.getExtension()).extracting(Extension::getUrl).containsExactlyInAnyOrder(
				"http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-datetime-extension",
				"http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-identifier-extension");

		// Then - find PNG attachment
		Communication.CommunicationPayloadComponent pngPayload = comm.getPayload().stream()
				.filter(p -> p.hasContentAttachment()
						&& "image/png".equals(p.getContentAttachment().getContentType()))
				.findFirst().orElseThrow();

		Attachment pngAttachment = pngPayload.getContentAttachment();
		assertThat(pngAttachment.getTitle()).isEqualTo("billede");
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Message with high priority                                           ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void fromMailToCareCommunication_highPriority_priorityIsNotSetWithDefaultCategory() {
		// Given - highPriority is set on Mail but category is "other" (default)
		// Per FHIR constraint medcom-careCommunication-5, priority is only allowed
		// when category is "regarding-referral"
		Mail mail = createBasicMail();
		mail.setHighPriority(true);
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		Communication comm = findResource(bundle, Communication.class);

		// Then - priority must NOT be set since category is not "regarding-referral"
		assertThat(comm.hasPriority()).isFalse();
	}

	@Test
	void fromMailToCareCommunication_highPriorityWithReferralCategory_priorityIsAsap() {
		Mail mail = createBasicMail();
		mail.setHighPriority(true);
		mail.setCategory(CareCommunicationCategory.REGARDING_REFERRAL);
		Sender sender = createSender();

		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		Communication comm = findResource(bundle, Communication.class);

		assertThat(comm.getPriority()).isEqualTo(Communication.CommunicationPriority.ASAP);
	}

	@Test
	void fromCareCommunicationToMail_absoluteFullUrls_identifiersAreLogicalIds() throws Exception {
		// Given — MedComs egen testfil, hvor fullUrl er en absolut URL
		Bundle bundle = medcomDuplicateFirst();

		// When
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then
		assertThat(result.mail().getLetterIdentifier())
				.isEqualTo("e49ad4b0-537a-442c-b624-e0ae956410da");
		assertThat(result.mail().getEnvelopeIdentifier())
				.isEqualTo("R-Tek-K-dublicate-5de12884-eae7-4fd3-ba4a-d8b56be4baff");
	}

	@Test
	void fromCareCommunicationToMail_cprAndReplacement_prefersTheRealCpr() throws Exception {
		// Given — MedComs eksempel bærer både X-eCPR og CPR, og lægger erstatningsnummeret først
		Bundle bundle = medcomFixture("patient-med-cpr-og-erstatningsnummer.json");

		// When
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then
		assertThat(result.mail().getPatient().getCpr()).isEqualTo("2509479989");
		assertThat(result.mail().getPatient().isAlternativeIdentifier()).isFalse();
		assertThat(result.mail().getPatient().getOtherIdentifiers())
				.as("afsenderen kender måske patienten på erstatningsnummeret, så det må ikke kasseres")
				.isEqualTo("e-CPR 0703921VJ4");
	}

	@Test
	void fromCareCommunicationToMail_familyNameAbsent_showsOnlyGivenName() throws Exception {
		// Given — MedComs R-Tek-B har efternavnet som data-absent-reason
		Bundle bundle = medcomFixture("besked-med-tidszone.json");

		// When
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then
		assertThat(result.mail().getPatient().getName()).isEqualTo("Peter");
	}

	@Test
	void specificRecipient_practitionerNameWithoutValues_showsOnlyTheRole() throws Exception {
		// Given — et efternavn med data-absent-reason har ingen værdi
		Bundle bundle = medcomFixture("besked-med-bilag.json");
		org.hl7.fhir.r4.model.HumanName udenVaerdi = new org.hl7.fhir.r4.model.HumanName();
		udenVaerdi.getFamilyElement().addExtension("http://hl7.org/fhir/StructureDefinition/data-absent-reason", new org.hl7.fhir.r4.model.CodeType("unknown"));
		findResources(bundle, Practitioner.class).forEach(practitioner -> practitioner.setName(List.of(udenVaerdi)));

		// When / Then
		assertThat(mapper.specificRecipientOf(bundle)).isEqualTo("Visitator");
	}

	@Test
	void fromCareCommunicationToMail_threeIdentifiers_keepsBothReplacementNumbers() throws Exception {
		// Given — MedComs eksempel med CPR, X-eCPR og D-eCPR på samme patient
		String xml = new String(FhirCareCommunicationMapperTest.class.getResourceAsStream(
				"/fixtures/carecommunication-receive/patient-med-cpr-og-to-erstatningsnumre.xml").readAllBytes(),
				StandardCharsets.UTF_8);
		Bundle bundle = (Bundle) FhirContext.forR4().newXmlParser().parseResource(xml);

		// When
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then
		assertThat(result.mail().getPatient().getCpr()).isEqualTo("2509479989");
		assertThat(result.mail().getPatient().getOtherIdentifiers())
				.isEqualTo("e-CPR 0703921VJ5, e-CPR 1206550VK8");
	}

	@Test
	void fromCareCommunicationToMail_attachment_keepsTheSendersCreationTime() throws Exception {
		// Given — bilaget er oprettet i 2023, længe før beskeden blev sendt
		Bundle bundle = medcomFixture("besked-med-bilag.json");

		// When
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then
		assertThat(result.mail().getReferences())
				.extracting(Reference::getCreated)
				.contains(java.time.LocalDateTime.of(2023, 2, 25, 8, 0));
	}

	@Test
	void fromCareCommunicationToMail_withoutTopic_subjectHasFallback() throws Exception {
		// Given — MedComs egen testfil har ingen topic, og emnet er obligatorisk hos os
		Bundle bundle = medcomDuplicateFirst();

		// When
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then
		assertThat(result.mail().getSubject()).isEmpty();
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Round-trip: Mail → Bundle → Mail                                     ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void roundTrip_mailToBundleAndBack_preservesSubject() {
		// Given
		Mail original = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(original, sender, Map.of());
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then
		assertThat(result.mail().getSubject()).isEqualTo(original.getSubject());
	}

	@Test
	void roundTrip_mailToBundleAndBack_preservesPatient() {
		// Given
		Mail original = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(original, sender, Map.of());
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then
		assertThat(result.mail().getPatient().getCpr()).isEqualTo("1111111118");
		assertThat(result.mail().getPatient().getName()).isEqualTo("Et patient navn");
		assertThat(result.mail().getPatient().isAlternativeIdentifier()).isFalse();
	}

	@Test
	void roundTrip_mailToBundleAndBack_preservesOrganizations() {
		// Given
		Mail original = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(original, sender, Map.of());
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then - sender org becomes mail.sender
		assertThat(result.mail().getSender().getEanIdentifier()).isEqualTo("123456789");

		// Then - receiver org becomes mail.recipient
		assertThat(result.mail().getRecipient().getEanIdentifier()).isEqualTo("222222222");
	}

	@Test
	void roundTrip_mailToBundleAndBack_preservesContent() {
		// Given
		Mail original = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(original, sender, Map.of());
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then - content survives HTML → plaintext → HTML round trip
		assertThat(result.mail().getContent()).contains("Lorem ipsum");
	}

	@Test
	void roundTrip_withAttachments_preservesAttachmentData() {
		// Given
		Mail original = createMailWithAttachments();
		Sender sender = createSender();
		byte[] pdfBytes = "PDF-binary-content".getBytes(StandardCharsets.UTF_8);
		Map<String, byte[]> attachmentData = Map.of("attach-1", pdfBytes);

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(original, sender, attachmentData);
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(bundle);

		// Then - at least one attachment is present with data
		assertThat(result.mail().getReferences()).isNotEmpty();
		assertThat(result.attachmentData()).isNotEmpty();
		assertThat(result.attachmentData().values().iterator().next()).isEqualTo(pdfBytes);
	}

	@Test
	void roundTrip_viaJsonSerialization_producesEquivalentMail() {
		// Given
		Mail original = createBasicMail();
		Sender sender = createSender();

		// When - serialize to JSON and parse back
		Bundle bundle = mapper.fromMailToCareCommunication(original, sender, Map.of());
		String xml = mapper.toXml(bundle);
		Bundle parsed = mapper.fromXml(xml);
		FhirCareCommunicationMapper.IncomingCareCommunication result = mapper.fromCareCommunicationToMail(parsed);

		// Then
		assertThat(result.mail().getSubject()).isEqualTo(original.getSubject());
		assertThat(result.mail().getPatient().getCpr()).isEqualTo("1111111118");
		assertThat(result.mail().getContent()).contains("Lorem ipsum");
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  test alternative identifier                                       ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void fromMailToCareCommunication_alternativeIdentifier_usesEcprSystem() {
		// Given
		Mail mail = createBasicMail();
		mail.getPatient().setAlternativeIdentifier(true);
		mail.getPatient().setCpr("0109709989");
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		org.hl7.fhir.r4.model.Patient patient = findResource(bundle, org.hl7.fhir.r4.model.Patient.class);

		// Then
		assertThat(patient.getIdentifierFirstRep().getSystem()).isEqualTo("urn:oid:1.2.208.176.1.6.1.1");
		assertThat(patient.getIdentifierFirstRep().getValue()).isEqualTo("0109709989");
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  HTML ↔ plain text conversion                                         ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void htmlToPlainText_convertsLineBreaks() {
		assertThat(FhirCareCommunicationMapper.htmlToPlainText("Linje 1<br/>Linje 2"))
				.isEqualTo("Linje 1\nLinje 2");
	}

	@Test
	void htmlToPlainText_stripsTags() {
		assertThat(FhirCareCommunicationMapper.htmlToPlainText("<p><b>Fed</b> tekst</p>"))
				.isEqualTo("Fed tekst");
	}

	@Test
	void htmlToPlainText_decodesEntities() {
		assertThat(FhirCareCommunicationMapper.htmlToPlainText("A &amp; B &lt; C"))
				.isEqualTo("A & B < C");
	}

	@Test
	void htmlToPlainText_handlesNullAndEmpty() {
		assertThat(FhirCareCommunicationMapper.htmlToPlainText(null)).isEmpty();
		assertThat(FhirCareCommunicationMapper.htmlToPlainText("")).isEmpty();
	}

	@Test
	void plainTextToHtml_convertsNewlines() {
		assertThat(FhirCareCommunicationMapper.plainTextToHtml("Linje 1\nLinje 2"))
				.isEqualTo("Linje 1<br/>Linje 2");
	}

	@Test
	void plainTextToHtml_escapesHtmlChars() {
		assertThat(FhirCareCommunicationMapper.plainTextToHtml("A & B < C"))
				.isEqualTo("A &amp; B &lt; C");
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Utility method tests                                                 ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void mimeTypeFromFilename_resolvesCommonTypes() {
		assertThat(FhirCareCommunicationMapper.mimeTypeFromFilename("test.pdf")).isEqualTo("application/pdf");
		assertThat(FhirCareCommunicationMapper.mimeTypeFromFilename("photo.PNG")).isEqualTo("image/png");
		assertThat(FhirCareCommunicationMapper.mimeTypeFromFilename("scan.jpg")).isEqualTo("image/jpeg");
		assertThat(FhirCareCommunicationMapper.mimeTypeFromFilename("unknown.xyz")).isEqualTo("application/octet-stream");
	}

	/** Navnet er valgfrit i messaging-profilen, og kolonnen hos os må ikke være tom. */
	@Test
	void organizationWithoutName_fallsBackToItsLocationNumber() {
		Organization org = new Organization();
		org.addIdentifier().setSystem("https://www.gs1.org/gln").setValue("5790002631818");

		Recipient recipient = mapper.parseOrganization(org);

		assertThat(recipient.getFullOrganisationName()).isEqualTo("Lokationsnr. 5790002631818");
		assertThat(recipient.getShortOrganisationName()).isEqualTo("Lokationsnr. 5790002631818");
	}

	/** Receive 3.2.1.11: uden navn i beskeden skal navnet findes i SOR ud fra SOR-id'et. */
	@Test
	void organizationWithoutName_takesItsNameFromSor() {
		Organization org = new Organization();
		org.addIdentifier().setSystem("https://www.gs1.org/gln").setValue("5790002631818");
		org.addIdentifier().setSystem("urn:oid:1.2.208.176.1.1").setValue("123451000016001");
		FhirCareCommunicationMapper withSor = new FhirCareCommunicationMapper(fhirContext,
				sorId -> "123451000016001".equals(sorId) ? Optional.of("Klinik fra SOR") : Optional.empty());

		assertThat(withSor.parseOrganization(org).getFullOrganisationName()).isEqualTo("Klinik fra SOR");
	}

	/**
	 * 3.1.3.4: hvert afsnit skal vise den organisation der skrev det. I en tråd er det ikke
	 * nødvendigvis den der sendte beskeden.
	 */
	@Test
	void eachSegmentCarriesItsOwnSenderOrganisation() throws Exception {
		Bundle bundle = medcomFixture("videresendt-besked.json");

		List<MailPayload> payloads = mapper.payloadsFrom(bundle);

		assertThat(payloads).isNotEmpty();
		assertThat(payloads).extracting(MailPayload::getAuthorOrganisation).doesNotContainNull();
		// Den videresendende organisation har intet navn i fixturen (R 3.1.1.4).
		assertThat(payloads).extracting(MailPayload::getAuthorOrganisation).contains("Lokationsnr. 5790002631818");
	}

	/** Receive 3.1.3.3: et afsnits organisation uden navn skal også slås op i SOR, ikke kun beskedens afsender. */
	@Test
	void segmentOrganisationWithoutName_takesItsNameFromSor() throws Exception {
		FhirCareCommunicationMapper withSor = new FhirCareCommunicationMapper(fhirContext,
				sorId -> "1382601000016006".equals(sorId) ? Optional.of("Klinik fra SOR") : Optional.empty());

		List<MailPayload> payloads = withSor.payloadsFrom(medcomFixture("videresendt-besked.json"));

		assertThat(payloads).extracting(MailPayload::getAuthorOrganisation)
				.contains("Klinik fra SOR")
				.doesNotContain("Lokationsnr. 5790002631818");
	}

	/** Profilen kræver en entity pr. afsnit trinnet tilføjede — MedComs egne eksempler gør det. */
	@Test
	void provenanceNamesEveryPayloadTheStepAdded() {
		Mail mail = createMailWithAttachments();

		Bundle bundle = mapper.fromMailToCareCommunication(mail, createSender(), Map.of(
				"attach-1", "PDF-content".getBytes(StandardCharsets.UTF_8),
				"attach-2", "PNG-content".getBytes(StandardCharsets.UTF_8)));
		Communication comm = findResource(bundle, Communication.class);
		Provenance provenance = findResource(bundle, Provenance.class);

		List<String> navngivne = provenance.getEntity().stream()
				.filter(e -> e.getRole() == Provenance.ProvenanceEntityRole.SOURCE)
				.map(e -> e.getWhat().getIdentifier().getValue())
				.toList();
		assertThat(navngivne)
				.as("tekst plus to bilag giver tre afsnit, og hvert af dem skal navngives")
				.hasSize(comm.getPayload().size());
	}

	@Test
	void isAttachmentTypeAllowed_onlyMedComsSixTypes() {
		assertThat(FhirCareCommunicationMapper.isAttachmentTypeAllowed("henvisning.pdf")).isTrue();
		assertThat(FhirCareCommunicationMapper.isAttachmentTypeAllowed("scan.TIFF")).isTrue();
		assertThat(FhirCareCommunicationMapper.isAttachmentTypeAllowed("journal.doc")).isFalse();
		assertThat(FhirCareCommunicationMapper.isAttachmentTypeAllowed("program.exe")).isFalse();
	}

	@Test
	void filenameStem_removesExtension() {
		assertThat(FhirCareCommunicationMapper.filenameStem("dokument.pdf")).isEqualTo("dokument");
		assertThat(FhirCareCommunicationMapper.filenameStem("no-extension")).isEqualTo("no-extension");
		assertThat(FhirCareCommunicationMapper.filenameStem(null)).isEqualTo("attachment");
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Reply                                                                   ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void reply_reusesCommunicationIdentifierFromOriginal() {
		Mail original = createBasicMail();
		Sender originalSender = createSender();
		Bundle originalBundle = mapper.fromMailToCareCommunication(original, originalSender, Map.of());
		String originalCommIdentifier = findResource(originalBundle, Communication.class)
				.getIdentifierFirstRep().getValue();

		// Reply from the other side
		Mail reply = createBasicMail();
		reply.setContent("Mit svar");
		reply.setRecipient(createSenderAsRecipient()); // reply goes back
		Sender replySender = createSenderFromRecipient();

		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, replySender, Map.of(), originalBundle);
		Communication replyComm = findResource(replyBundle, Communication.class);

		assertThat(replyComm.getIdentifierFirstRep().getValue()).isEqualTo(originalCommIdentifier);
	}

	/** Svaret går til den enhed der skrev, også når SOR viser lokationsnummeret under en anden enhed. */
	@Test
	void reply_sendsToTheSorIdOfTheOrganisationInTheThread() {
		Bundle originalBundle = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());
		Mail reply = createBasicMail();
		Recipient writer = createSenderAsRecipient();
		writer.setSorCode("111111111");
		reply.setRecipient(writer);

		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, createSenderFromRecipient(), Map.of(), originalBundle);

		assertThat(findResource(replyBundle, MessageHeader.class).getDestinationFirstRep().getEndpoint()).endsWith("#id=987654321");
	}

	/** Vores organisation genbruges fra tråden med den SOR-kode modparten brugte; afsenderens endpoint skal følge den. */
	@Test
	void reply_sourceEndpointFollowsOurOrganisationInTheThread() {
		Bundle originalBundle = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());
		Mail reply = createBasicMail();
		reply.setRecipient(createSenderAsRecipient());
		Sender us = createSenderFromRecipient();
		us.setSorIdentifier("555555555");

		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, us, Map.of(), originalBundle);

		MessageHeader header = findResource(replyBundle, MessageHeader.class);
		String ourSor = findResources(replyBundle, Organization.class).stream()
				.filter(org -> AbstractFhirMapper.logicalId(org).equals(AbstractFhirMapper.logicalId(header.getSender().getReference())))
				.flatMap(org -> org.getIdentifier().stream())
				.filter(id -> "urn:oid:1.2.208.176.1.1".equals(id.getSystem()))
				.findFirst().orElseThrow().getValue();
		assertThat(ourSor).isNotEqualTo("555555555");
		assertThat(header.getSource().getEndpoint()).endsWith("#id=" + ourSor);
	}

	@Test
	void reply_activityIsReplyMessage() {
		Bundle originalBundle = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());

		Mail reply = createBasicMail();
		reply.setContent("Mit svar");
		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), originalBundle);

		// Find the new provenance (there will be 2 — original + new reply provenance)
		List<Provenance> provenances = findResources(replyBundle, Provenance.class);
		assertThat(provenances).hasSize(2);

		boolean hasReplyActivity = provenances.stream()
				.anyMatch(p -> "reply-message".equals(p.getActivity().getCodingFirstRep().getCode()));
		assertThat(hasReplyActivity).isTrue();
	}

	@Test
	void reply_stripsBase64DataFromHistoricalAttachments() {
		Mail original = createMailWithAttachments();
		byte[] pdfBytes = "PDF-data".getBytes(StandardCharsets.UTF_8);
		Map<String, byte[]> attachmentData = Map.of(
				"attach-1", pdfBytes,
				"attach-2", "PNG-data".getBytes(StandardCharsets.UTF_8));
		Bundle originalBundle = mapper.fromMailToCareCommunication(original, createSender(), attachmentData);

		Mail reply = createBasicMail();
		reply.setContent("Mit svar");
		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), originalBundle);

		Communication replyComm = findResource(replyBundle, Communication.class);

		// All historical attachments must have data stripped
		long attachmentsWithData = replyComm.getPayload().stream()
				.filter(Communication.CommunicationPayloadComponent::hasContentAttachment)
				.filter(p -> p.getContentAttachment().hasData())
				.count();
		assertThat(attachmentsWithData).isZero();
	}

	@Test
	void reply_bundleHasNoDoubleUrnPrefix() {
		Bundle originalBundle = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());

		Mail reply = createBasicMail();
		reply.setContent("Mit svar");
		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), originalBundle);

		String xml = mapper.toXml(replyBundle);
		assertThat(xml).doesNotContain("urn:uuid:urn:uuid:");
	}

	@Test
	void reply_hasRevisionEntityPointingToPreviousMessageHeader() {
		Bundle originalBundle = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());
		String originalHeaderId = findResource(originalBundle, MessageHeader.class).getIdElement().getIdPart();

		Mail reply = createBasicMail();
		reply.setContent("Mit svar");
		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), originalBundle);

		Provenance replyProv = findResources(replyBundle, Provenance.class).stream()
				.filter(p -> "reply-message".equals(p.getActivity().getCodingFirstRep().getCode()))
				.findFirst().orElseThrow();

		boolean hasRevisionToOriginal = replyProv.getEntity().stream()
				.filter(e -> e.getRole() == Provenance.ProvenanceEntityRole.REVISION)
				.anyMatch(e -> e.getWhat().getReference().contains(originalHeaderId));
		assertThat(hasRevisionToOriginal).isTrue();
	}

	/** Send 3.3.7.8: samme person i tråden er samme PractitionerRole og Practitioner. */
	@Test
	void reply_reusesTheAuthorAlreadyInTheThread() {
		Bundle original = mapper.fromMailToCareCommunication(authoredBy("Anna Larsen"), createSender(), Map.of());

		Bundle reply = mapper.fromMailToCareCommunicationReply(authoredBy("Anna Larsen"), createSender(), Map.of(), original);

		assertThat(idsOf(reply, PractitionerRole.class)).isEqualTo(idsOf(original, PractitionerRole.class));
		assertThat(idsOf(reply, Practitioner.class)).isEqualTo(idsOf(original, Practitioner.class));
	}

	@Test
	void reply_givesAnotherAuthorTheirOwnPractitioner() {
		Bundle original = mapper.fromMailToCareCommunication(authoredBy("Anna Larsen"), createSender(), Map.of());

		Bundle reply = mapper.fromMailToCareCommunicationReply(authoredBy("Bo Hansen"), createSender(), Map.of(), original);

		assertThat(idsOf(reply, PractitionerRole.class)).hasSize(2).containsAll(idsOf(original, PractitionerRole.class));
		assertThat(idsOf(reply, Practitioner.class)).hasSize(2).containsAll(idsOf(original, Practitioner.class));
	}

	/** Send 3.4.1.18: afsender og modtager med samme lokationsnummer er én Organization. */
	@Test
	void messageToOwnOrganisation_hasOneOrganisation() {
		Mail mail = createBasicMail();
		Recipient ownLocation = createSenderAsRecipient();
		// SOR viser lokationsnummeret under en anden enhed end den, afsenderen er konfigureret med.
		ownLocation.setSorCode("111111111");
		mail.setRecipient(ownLocation);

		Bundle bundle = mapper.fromMailToCareCommunication(mail, createSender(), Map.of());

		MessageHeader header = findResource(bundle, MessageHeader.class);
		assertThat(idsOf(bundle, Organization.class)).singleElement()
				.isEqualTo(AbstractFhirMapper.logicalId(header.getSender().getReference()))
				.isEqualTo(AbstractFhirMapper.logicalId(header.getDestinationFirstRep().getReceiver().getReference()));
		assertThat(header.getDestinationFirstRep().getEndpoint()).isEqualTo(header.getSource().getEndpoint());
	}

	@Test
	void replyInThreadWithTwoCopiesOfOneOrganisation_mergesThemAndKeepsTheAuthor() {
		Bundle original = mapper.fromMailToCareCommunication(authoredBy("Anna Larsen"), createSender(), Map.of());
		findResources(original, Organization.class).forEach(org -> org.getIdentifierFirstRep().setValue("123456789"));
		Mail reply = authoredBy("Anna Larsen");
		reply.setRecipient(createSenderAsRecipient());

		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), original);

		String organisation = idsOf(replyBundle, Organization.class).getFirst();
		assertThat(idsOf(replyBundle, Organization.class)).hasSize(1);
		assertThat(organisationReferences(replyBundle)).isNotEmpty().allMatch(("Organization/" + organisation)::equals);
		assertThat(idsOf(replyBundle, PractitionerRole.class)).isEqualTo(idsOf(original, PractitionerRole.class));
	}

	private static List<String> organisationReferences(Bundle bundle) {
		return bundle.getEntry().stream()
				.flatMap(entry -> FhirContext.forR4().newTerser()
						.getAllPopulatedChildElementsOfType(entry.getResource(), org.hl7.fhir.r4.model.Reference.class).stream())
				.map(org.hl7.fhir.r4.model.Reference::getReference)
				.filter(reference -> reference != null && reference.startsWith("Organization/"))
				.toList();
	}

	private static Mail authoredBy(String name) {
		Mail mail = createBasicMail();
		mail.setAuthorName(name);
		mail.setAuthorRole(PractitionerRoleCode.SYGEPLEJERSKE);
		return mail;
	}

	private static List<String> idsOf(Bundle bundle, Class<? extends org.hl7.fhir.r4.model.Resource> type) {
		return findResources(bundle, type).stream().map(AbstractFhirMapper::logicalId).toList();
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Forward                                                                 ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	@Test
	void forward_usesNewCommunicationIdentifier() {
		Bundle originalBundle = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());
		String originalCommIdentifier = findResource(originalBundle, Communication.class)
				.getIdentifierFirstRep().getValue();

		Mail forward = createBasicMail();
		forward.setContent("Videresendt");
		Bundle forwardBundle = mapper.fromMailToCareCommunicationForward(forward, createSender(), Map.of(), originalBundle, Map.of());

		Communication forwardComm = findResource(forwardBundle, Communication.class);
		assertThat(forwardComm.getIdentifierFirstRep().getValue()).isNotEqualTo(originalCommIdentifier);
	}

	/**
	 * Send protocol 3.4.3.4 asks a forward to carry "the previous Provenance instances and a new
	 * instance of Provenance", and MedCom's own forward example has both. The new one has to name the
	 * message being forwarded through a {@code revision} entity — that is the only link back, since a
	 * forward starts a new conversation with its own Communication.identifier, and MedCom's test bed
	 * reads the link straight off it.
	 */
	@Test
	void forward_keepsThreadHistoryAndNamesWhatItForwards() {
		Bundle originalBundle = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());
		String originalMessageHeaderId = findResource(originalBundle, MessageHeader.class).getIdElement().getIdPart();

		Mail forward = createBasicMail();
		forward.setContent("Videresendt");
		Bundle forwardBundle = mapper.fromMailToCareCommunicationForward(forward, createSender(), Map.of(), originalBundle, Map.of());

		List<Provenance> provenances = findResources(forwardBundle, Provenance.class);
		assertThat(provenances)
				.describedAs("the original message's Provenance plus one for the forward")
				.hasSize(2);

		Provenance forwardProvenance = provenances.stream()
				.filter(p -> "forward-message".equals(p.getActivity().getCodingFirstRep().getCode()))
				.findFirst()
				.orElseThrow(() -> new AssertionError("No Provenance with activity forward-message"));
		assertThat(forwardProvenance.getEntity())
				.filteredOn(entity -> entity.getRole() == Provenance.ProvenanceEntityRole.REVISION)
				.singleElement()
				.satisfies(entity -> assertThat(entity.getWhat().getReference())
						.isEqualTo("MessageHeader/" + originalMessageHeaderId));

		assertThat(provenances)
				.describedAs("the original new-message Provenance travels with the thread")
				.anySatisfy(p -> assertThat(p.getActivity().getCodingFirstRep().getCode()).isEqualTo("new-message"));
	}

	@Test
	void forward_rePopulatesHistoricalAttachmentData() {
		Mail original = createMailWithAttachments();
		byte[] pdfBytes = "original-PDF-data".getBytes(StandardCharsets.UTF_8);
		Map<String, byte[]> originalAttachmentData = Map.of("attach-1", pdfBytes, "attach-2", new byte[]{1, 2, 3});
		Bundle originalBundle = mapper.fromMailToCareCommunication(original, createSender(), originalAttachmentData);
		Communication.CommunicationPayloadComponent dokument = dokumentIn(originalBundle);
		dokument.getContentAttachment().setData(null);   // et svar bærer tidligere bilag uden data
		String identifier = ((org.hl7.fhir.r4.model.Identifier) dokument.getExtensionByUrl(
				"http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-identifier-extension").getValue()).getValue();
		byte[] fraTraaden = "fra-traaden".getBytes(StandardCharsets.UTF_8);

		Mail forward = createBasicMail();
		forward.setContent("Videresendt");
		Bundle forwardBundle = mapper.fromMailToCareCommunicationForward(forward, createSender(), Map.of(), originalBundle,
				Map.of(identifier, fraTraaden));

		assertThat(dokumentIn(forwardBundle).getContentAttachment().getData()).isEqualTo(fraTraaden);
	}

	private static Communication.CommunicationPayloadComponent dokumentIn(Bundle bundle) {
		return findResource(bundle, Communication.class).getPayload().stream()
				.filter(p -> p.hasContentAttachment() && "dokument".equals(p.getContentAttachment().getTitle()))
				.findFirst().orElseThrow();
	}

	@Test
	void forward_bundleHasNoDoubleUrnPrefix() {
		Bundle originalBundle = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());

		Mail forward = createBasicMail();
		forward.setContent("Videresendt");
		Bundle forwardBundle = mapper.fromMailToCareCommunicationForward(forward, createSender(), Map.of(), originalBundle, Map.of());

		String xml = mapper.toXml(forwardBundle);
		assertThat(xml).doesNotContain("urn:uuid:urn:uuid:");
	}

	/**
	 * medcom-careCommunication-6 kræver kun et emne når kategorien er 'other', så en besked uden
	 * emne må ikke få et opfundet et med.
	 */
	@Test
	void newMessageWithoutSubject_carriesNoTopic() {
		Mail mail = createBasicMail();
		mail.setSubject("");
		mail.setCategory(CareCommunicationCategory.REGARDING_REFERRAL);

		Communication comm = findResource(
				mapper.fromMailToCareCommunication(mail, createSender(), Map.of()), Communication.class);

		assertThat(comm.hasTopic()).isFalse();
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Test data builders                                                   ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

	private static Mail createBasicMail() {
		Mail mail = new Mail();
		mail.setSubject("Et emne");
		mail.setContent("Lorem ipsum dolor sit amet, consectetur adipiscing elit.");
		mail.setHighPriority(false);
		mail.setFolder(Folder.SENT);
		mail.setDraft(false);
		mail.setRecipient(createRecipient());
		mail.setPatient(createPatient());
		mail.setReferences(new ArrayList<>());
		return mail;
	}

	/**
	 * Use cases S2.A2 and S3.A2. A reply carried the thread's category and topic no matter what the
	 * sender had put in the draft, so changing either was silently discarded on send.
	 */
	@Test
	void reply_usesTheCategoryAndTopicTheReplyStates() {
		Mail original = createBasicMail();
		original.setCategory(CareCommunicationCategory.EXAMINATION_RESULTS);
		original.setSubject("Oprindeligt emne");
		Bundle originalBundle = mapper.fromMailToCareCommunication(original, createSender(), Map.of());

		Mail reply = createBasicMail();
		reply.setCategory(CareCommunicationCategory.NURSING);
		reply.setSubject("Nyt emne");
		Communication communication = findResource(
				mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), originalBundle),
				Communication.class);

		assertThat(communication.getCategoryFirstRep().getCodingFirstRep().getCode()).isEqualTo("nursing");
		assertThat(communication.getTopic().getText()).isEqualTo("Nyt emne");
	}

	/**
	 * The other half of the same rule: the reply draft the UI builds carries no category, so without
	 * the fallback every reply would drop the thread's.
	 */
	@Test
	void reply_keepsTheThreadsCategoryWhenTheReplyStatesNone() {
		Mail original = createBasicMail();
		original.setCategory(CareCommunicationCategory.EXAMINATION_RESULTS);
		original.setSubject("Oprindeligt emne");
		Bundle originalBundle = mapper.fromMailToCareCommunication(original, createSender(), Map.of());

		Mail reply = createBasicMail();
		reply.setCategory(null);
		reply.setSubject(null);
		Communication communication = findResource(
				mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), originalBundle),
				Communication.class);

		assertThat(communication.getCategoryFirstRep().getCodingFirstRep().getCode())
				.isEqualTo("examination-results");
		assertThat(communication.getTopic().getText()).isEqualTo("Oprindeligt emne");
	}

	/**
	 * Use case S2.A1, "Reply to CareCommunication with attached files". The reply path had no
	 * attachment handling at all, so a reply carrying a file went out with the file silently missing —
	 * the message looked fine and simply did not have what the sender attached.
	 */
	@Test
	void reply_carriesTheAttachmentsTheReplyItselfAdds() {
		Bundle originalBundle = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());

		Mail reply = createMailWithAttachments();
		reply.setContent("Svar med bilag");
		byte[] pdf = "svar-PDF".getBytes(StandardCharsets.UTF_8);
		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(
				reply, createSender(), Map.of("attach-1", pdf, "attach-2", new byte[]{9}), originalBundle);

		Communication communication = findResource(replyBundle, Communication.class);
		List<Attachment> attachments = communication.getPayload().stream()
				.filter(Communication.CommunicationPayloadComponent::hasContentAttachment)
				.map(Communication.CommunicationPayloadComponent::getContentAttachment)
				.toList();

		assertThat(attachments).hasSize(2);
		assertThat(attachments).extracting(Attachment::getContentType)
				.containsExactly("application/pdf", "image/png");
		assertThat(attachments.getFirst().getData()).isEqualTo(pdf);
	}

	private static Mail createMailWithAttachments() {
		Mail mail = createBasicMail();

		Reference pdfRef = new Reference();
		pdfRef.setObjectIdentifier("attach-1");
		pdfRef.setReferenceType(ReferenceType.BIN);
		pdfRef.setFilename("dokument.pdf");
		pdfRef.setObjectOriginalSize(1024L);
		pdfRef.setMail(mail);

		Reference pngRef = new Reference();
		pngRef.setObjectIdentifier("attach-2");
		pngRef.setReferenceType(ReferenceType.BIN);
		pngRef.setFilename("billede.png");
		pngRef.setObjectOriginalSize(2048L);
		pngRef.setMail(mail);

		mail.setReferences(new ArrayList<>(List.of(pdfRef, pngRef)));
		return mail;
	}

	private static Patient createPatient() {
		Patient patient = new Patient();
		patient.setCpr("1111111118");
		patient.setName("Et patient navn");
		patient.setAlternativeIdentifier(false);
		patient.setEpisodeOfCareStatusCode(EpisodeOfCareStatusCode.inaktiv);
		return patient;
	}

	private static Sender createSender() {
		Sender sender = new Sender();
		sender.setEanIdentifier("123456789");
		sender.setIdentifierCode(IdentifierCode.lokationsnummer);
		sender.setIdentifier("987654321");
		sender.setOrganisationName("En afsender");
		return sender;
	}

	private static Recipient createRecipient() {
		Recipient recipient = new Recipient();
		recipient.setEanIdentifier("222222222");
		recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
		recipient.setIdentifier("22222222");
		recipient.setShortOrganisationName("En modtager");
		recipient.setFullOrganisationName("En modtager");
		return recipient;
	}

	private static Recipient createSenderAsRecipient() {
		// Represents "original sender" when it becomes the recipient of a reply
		Recipient recipient = new Recipient();
		recipient.setEanIdentifier("123456789");
		recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
		recipient.setIdentifier("987654321");
		recipient.setShortOrganisationName("En afsender");
		recipient.setFullOrganisationName("En afsender");
		return recipient;
	}

	private static Sender createSenderFromRecipient() {
		// Represents "original recipient" when it becomes the sender of a reply
		Sender sender = new Sender();
		sender.setEanIdentifier("222222222");
		sender.setIdentifierCode(IdentifierCode.lokationsnummer);
		sender.setIdentifier("22222222");
		sender.setOrganisationName("En modtager");
		return sender;
	}

	// ╔══════════════════════════════════════════════════════════════════════════╗
	// ║  Bundle navigation helpers                                            ║
	// ╚══════════════════════════════════════════════════════════════════════════╝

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
