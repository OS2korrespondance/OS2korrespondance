package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Inbox;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import dk.digitalidentity.medcommailbox.model.entity.enums.EpisodeOfCareStatusCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReferenceType;
import dk.digitalidentity.medcommailbox.service.FhirProfileValidationService;
import dk.digitalidentity.medcommailbox.service.MailService;
import dk.digitalidentity.medcommailbox.service.MedcomLogService;
import dk.digitalidentity.medcommailbox.service.MedcomSenderService;
import dk.digitalidentity.medcommailbox.service.S3Service;
import dk.digitalidentity.medcommailbox.service.receivers.FhirMailReceiver;
import org.hl7.fhir.r4.model.Attachment;
import org.hl7.fhir.r4.model.CareTeam;
import org.hl7.fhir.r4.model.Communication;
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.MessageHeader;
import org.hl7.fhir.r4.model.Narrative;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.PractitionerRole;
import org.hl7.fhir.r4.model.Organization;
import org.hl7.fhir.r4.model.Provenance;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Validates generated FHIR Bundles against the MedCom CareCommunication v5.0 StructureDefinitions.
 * <p>
 * Validation runs through {@link FhirProfileValidationService} — the same chain the receive flow
 * uses — so a bundle this test calls conformant is one the application itself would accept.
 * <p>
 * Nothing is suppressed: every error and fatal counts. An earlier version of these tests filtered
 * out four message ids as "known validator limitations"; they were symptoms of the versioned
 * canonical URL lookup that {@link VersionTolerantValidationSupportChain} fixes, and suppressing
 * them hid real profile violations.
 */
class FhirCareCommunicationValidationTest {

	private static FhirContext fhirContext;
	private static FhirCareCommunicationMapper mapper;
	private static FhirProfileValidationService validationService;

	@BeforeAll
	static void setUp() {
		fhirContext = FhirContext.forR4();
		mapper = new FhirCareCommunicationMapper(fhirContext);
		validationService = new FhirProfileValidationService(fhirContext);
	}

	/**
	 * Autosvaret er den eneste besked ingen bruger har udfyldt, og validering før afsendelse gør en
	 * manglende forfatterrolle til en afvisning i stedet for en ugyldig besked hos modtageren.
	 */
	@Test
	void autoReplyValidatesAgainstMedComProfile() {
		Mail original = createBasicMail();
		original.setSender(createRecipient());
		Inbox inbox = new Inbox();
		inbox.setAutoReplyMessage("Postkassen er ubemandet indtil på mandag.");

		Mail reply = FhirMailReceiver.autoReplyMail(original, inbox, createSender());

		assertErrorFree(mapper.fromMailToCareCommunication(reply, createSender(), Map.of()));
	}

	/**
	 * Postkassen kan være konfigureret med et kommunenummer, fordi XDIS91 tager hvad som helst.
	 * FHIR gør ikke: SOR-koden er påkrævet og skal have mindst elleve cifre.
	 */
	@Test
	void senderSorIdentifierIsUsedInsteadOfTheXdisIdentifier() {
		Sender kommune = new Sender();
		kommune.setEanIdentifier("5790000209354");
		kommune.setIdentifier("461");
		kommune.setIdentifierCode(IdentifierCode.kommunenummer);
		kommune.setSorIdentifier("953741000016009");
		kommune.setOrganisationName("Postkasse med kommunenummer");

		Bundle bundle = mapper.fromMailToCareCommunication(createBasicMail(), kommune, Map.of());

		assertThat(bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Organization.class::isInstance)
				.map(Organization.class::cast)
				.filter(o -> o.getIdentifier().stream()
						.anyMatch(i -> "5790000209354".equals(i.getValue())))
				.flatMap(o -> o.getIdentifier().stream())
				.filter(i -> "urn:oid:1.2.208.176.1.1".equals(i.getSystem()))
				.map(org.hl7.fhir.r4.model.Identifier::getValue))
				.containsExactly("953741000016009");

		assertErrorFree(bundle);
	}

	@Test
	void normalMessage_validatesAgainstMedComProfile() {
		// Given
		Mail mail = createBasicMail();
		Sender sender = createSender();

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		assertErrorFree(bundle);
	}

	@Test
	void messageWithAttachments_validatesAgainstMedComProfile() {
		// Given
		Mail mail = createMailWithAttachments();
		Sender sender = createSender();
		Map<String, byte[]> attachmentData = Map.of(
				"attach-1", "PDF-content".getBytes(StandardCharsets.UTF_8),
				"attach-2", "PNG-content".getBytes(StandardCharsets.UTF_8)
		);

		// When
		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, attachmentData);
		assertErrorFree(bundle);
	}

	@Test
	void messageWithFreeTextRole_validatesAgainstMedComProfile() {
		Mail mail = createBasicMail();
		mail.setAuthorRole(null);
		mail.setAuthorRoleText("Sundhedskoordinator");
		Sender sender = createSender();

		Bundle bundle = mapper.fromMailToCareCommunication(mail, sender, Map.of());
		assertErrorFree(bundle);
	}

	@Test
	void replyMessage_validatesAgainstMedComProfile() {
		Mail original = createBasicMail();
		Bundle originalBundle = mapper.fromMailToCareCommunication(original, createSender(), Map.of());

		Mail reply = createBasicMail();
		reply.setContent("Svar til validering");
		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), originalBundle);

		assertErrorFree(replyBundle);
	}

	@Test
	void forwardMessage_validatesAgainstMedComProfile() {
		Mail original = createBasicMail();
		Bundle originalBundle = mapper.fromMailToCareCommunication(original, createSender(), Map.of());

		Mail forward = createBasicMail();
		forward.setContent("Videresendelse til validering");
		Bundle forwardBundle = mapper.fromMailToCareCommunicationForward(forward, createSender(), Map.of(), originalBundle, Map.of());

		assertErrorFree(forwardBundle);
	}

	/**
	 * The interesting forward: the original recipient passes the thread on to a third party.
	 * The historical payloads were assigned by the original sender, which is now neither sender
	 * nor receiver — so its Organization has to travel with the message or
	 * {@code payload.extension:identifier.assigner} dangles.
	 */
	@Test
	void forwardByAnotherOrganisation_validatesAgainstMedComProfile() {
		Mail original = createBasicMail();
		Bundle originalBundle = mapper.fromMailToCareCommunication(original, createSender(), Map.of());

		Mail forward = createBasicMail();
		forward.setContent("Videresendt til egen læge");
		forward.setRecipient(createThirdPartyRecipient());

		Bundle forwardBundle = mapper.fromMailToCareCommunicationForward(
				forward, createForwardingSender(), Map.of(), originalBundle, Map.of());

		assertErrorFree(forwardBundle);

		List<Organization> organizations = forwardBundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Organization.class::isInstance)
				.map(Organization.class::cast)
				.toList();
		assertThat(organizations)
				.describedAs("original sender, forwarder and new receiver must all be in the bundle")
				.hasSize(3);
	}


	/**
	 * Replies and forwards are built on the message being answered, and its shape is the sender's
	 * choice, not ours. Addressing entries by {@code urn:uuid:} is as legal as by absolute URL — it is
	 * what this mapper itself did until absolute fullUrls came in — so carrying resources over from
	 * such a bundle has to produce references that resolve here.
	 * <p>
	 * No partner is known to send this form: MedCom's test bed uses absolute REST URLs, whose
	 * references are already relative. The test guards the case rather than reproducing a seen one.
	 */
	@Test
	void replyAndForwardOnUrnAddressedBundle_validateAgainstMedComProfile() {
		Bundle stored = asUrnAddressed(
				mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of()));

		Mail reply = createBasicMail();
		reply.setContent("Svar på en urn-adresseret besked");
		assertErrorFree(mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), stored));

		// Re-derived, not reused: the reply above consumed a bundle in the old shape, and the forward
		// has to meet one too rather than whatever the reply left behind.
		Bundle storedAgain = asUrnAddressed(
				mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of()));
		Mail forward = createBasicMail();
		forward.setContent("Videresendelse af en urn-adresseret besked");
		assertErrorFree(mapper.fromMailToCareCommunicationForward(forward, createSender(), Map.of(), storedAgain, Map.of()));
	}

	/**
	 * MedCom's standard allows either serialisation, and which one arrives is the sender's choice —
	 * MedCom's test bed hands one test case's message out as JSON and the rest as XML, announcing
	 * nothing. A reply built on a JSON message has to come out as conformant as one built on XML.
	 */
	@Test
	void replyOnJsonMessage_validatesAgainstMedComProfile() {
		Bundle original = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());
		String json = fhirContext.newJsonParser().encodeResourceToString(original);
		assertThat(mapper.parseBundle(json).getEntry())
				.describedAs("the JSON message parses to the same bundle the XML one would")
				.hasSameSizeAs(original.getEntry());

		Mail reply = createBasicMail();
		reply.setContent("Svar på en besked modtaget som JSON");
		assertErrorFree(mapper.fromMailToCareCommunicationReply(
				reply, createSender(), Map.of(), mapper.parseBundle(json)));
	}

	/**
	 * Forwarding a file without writing anything.
	 * <p>
	 * The profile requires {@code Provenance.entity:payload}, and each Provenance names the payload
	 * its own step added — MedCom's forward example pairs them one to one. The forward Provenance used
	 * to get a source entity only when the forwarder wrote a note, so a forward carrying just a file
	 * came out missing a required slice: invalid, and only discovered by whoever received it.
	 */
	@Test
	void forwardWithAttachmentButNoNote_validatesAgainstMedComProfile() {
		Bundle original = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());

		Mail forward = createMailWithAttachment();
		forward.setContent("");
		assertErrorFree(mapper.fromMailToCareCommunicationForward(
				forward, createSender(), Map.of("attach-1", new byte[]{1, 2, 3}), original, Map.of()));
	}

	/**
	 * A reply is built from the message it answers, and everything the mapper does — resetting ids,
	 * rewriting references — is in place. Adding carried-over resources without copying them first
	 * edited the caller's bundle, so the message being answered silently changed shape underneath it.
	 */
	@Test
	void buildingAReplyDoesNotChangeTheMessageItAnswers() {
		Bundle stored = asUrnAddressed(
				mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of()));
		String before = fhirContext.newXmlParser().encodeResourceToString(stored);

		Mail reply = createBasicMail();
		reply.setContent("Svar");
		mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), stored);

		assertThat(fhirContext.newXmlParser().encodeResourceToString(stored)).isEqualTo(before);
	}

	/**
	 * A MedCom message can attach a document as the file itself or as a link to where it lives. Only
	 * the first was carried into FHIR, so a linked document was dropped on conversion — and dropped
	 * again on the way back in, where an attachment without bytes was skipped outright.
	 * <p>
	 * The link carries no content type and no creation date on purpose: a URL does not say what it
	 * serves, and the document at the other end was not created by this message. The profile makes
	 * both mustSupport but optional, and requires only the title.
	 */
	@Test
	void messageWithLinkedDocument_validatesAndSurvivesTheRoundTrip() {
		Mail mail = createBasicMail();
		Reference link = new Reference();
		link.setReferenceType(ReferenceType.URL);
		link.setReferenceUrl("https://www.sundhed.dk/borger/patienthaandbogen/");
		link.setReferenceDescription("Patienthåndbogen");
		link.setMail(mail);
		mail.setReferences(new ArrayList<>(List.of(link)));

		Bundle bundle = mapper.fromMailToCareCommunication(mail, createSender(), Map.of());
		assertErrorFree(bundle);

		Communication communication = bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Communication.class::isInstance)
				.map(Communication.class::cast)
				.findFirst()
				.orElseThrow();
		Attachment attachment = communication.getPayload().stream()
				.filter(Communication.CommunicationPayloadComponent::hasContentAttachment)
				.map(Communication.CommunicationPayloadComponent::getContentAttachment)
				.findFirst()
				.orElseThrow(() -> new AssertionError("The linked document produced no attachment payload"));
		assertThat(attachment.getUrl()).isEqualTo("https://www.sundhed.dk/borger/patienthaandbogen/");
		assertThat(attachment.getTitle()).isEqualTo("Patienthåndbogen");
		assertThat(attachment.hasContentType())
				.describedAs("a URL does not say what it serves, so nothing is claimed")
				.isFalse();

		Reference readBack = mapper.fromCareCommunicationToMail(bundle).mail().getReferences().stream()
				.filter(r -> r.getReferenceType() == ReferenceType.URL)
				.findFirst()
				.orElseThrow(() -> new AssertionError("The link did not survive being read back in"));
		assertThat(readBack.getReferenceUrl()).isEqualTo("https://www.sundhed.dk/borger/patienthaandbogen/");
		assertThat(readBack.getReferenceDescription()).isEqualTo("Patienthåndbogen");
	}

	/** Protokoltrin 3.4.1.13: forløbet skal også følge med når tråden sendes videre. */
	@Test
	void forwardKeepsTheCareEpisodeTheThreadIsAbout() {
		Bundle original = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());
		addCareEpisodeTo(original);

		Mail forward = createBasicMail();
		forward.setContent("Videresendt besked om et forløb");
		Bundle forwardBundle = mapper.fromMailToCareCommunicationForward(
				forward, createSender(), Map.of(), original, Map.of());

		assertErrorFree(forwardBundle);

		Encounter carried = forwardBundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Encounter.class::isInstance)
				.map(Encounter.class::cast)
				.findFirst()
				.orElseThrow(() -> new AssertionError("The forward dropped the care episode"));
		assertThat(carried.getEpisodeOfCareFirstRep().getIdentifier().getValue())
				.isEqualTo("urn:uuid:39e3e169-9ece-4ba4-bd24-2e0fbeebc333");
	}

	/**
	 * A care episode belongs to the thread, not to any one message in it: it is the admission or course
	 * of treatment the conversation is about. A reply used to drop it, because the reply carries the
	 * thread's history forward and the Encounter was not among the resources it knew to bring.
	 */
	@Test
	void replyKeepsTheCareEpisodeTheThreadIsAbout() {
		Bundle original = mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of());
		String encounterId = addCareEpisodeTo(original);

		Mail reply = createBasicMail();
		reply.setContent("Svar på en besked om et forløb");
		Bundle replyBundle = mapper.fromMailToCareCommunicationReply(reply, createSender(), Map.of(), original);

		assertErrorFree(replyBundle);

		Encounter carried = replyBundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Encounter.class::isInstance)
				.map(Encounter.class::cast)
				.findFirst()
				.orElseThrow(() -> new AssertionError("The reply dropped the care episode"));
		assertThat(carried.getEpisodeOfCareFirstRep().getIdentifier().getValue())
				.isEqualTo("urn:uuid:39e3e169-9ece-4ba4-bd24-2e0fbeebc333");

		Communication communication = replyBundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Communication.class::isInstance)
				.map(Communication.class::cast)
				.findFirst()
				.orElseThrow();
		assertThat(communication.getEncounter().getReference())
				.describedAs("and still says which episode it belongs to")
				.isEqualTo("Encounter/" + encounterId);
	}

	/** Send 3.3.4.4 og Receive 3.1.1.4: modpartens specifikke afsender vises og bliver svarets specifikke modtager. */
	@Test
	void replyAddressesTheSpecificSender() {
		Bundle received = withSpecificSenderAndRecipient(
				mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of()));

		Mail shown = mapper.fromCareCommunicationToMail(received).mail();
		assertThat(shown.getSpecificSender()).isEqualTo("Specifik afsender");
		assertThat(shown.getSpecificRecipient()).isEqualTo("Specifik Modtager, Visitator");

		Bundle reply = mapper.fromMailToCareCommunicationReply(
				replyToOriginalSender(), createForwardingSender(), Map.of(), received);

		assertErrorFree(reply);
		assertThat(resourcesIn(reply, Communication.class).getFirst().getRecipientFirstRep().getReference())
				.isEqualTo("CareTeam/" + SPECIFIC_SENDER_ID);
		assertThat(resourcesIn(reply, CareTeam.class)).hasSize(1);
	}

	/** Send 3.3.4.4 og ITB cc-technical-05: svaret er fra den modparten skrev til, og den afsendte besked viser begge parter — også på et autosvar. */
	@Test
	void sentAutoReplyShowsTheSpecificPartiesItWasSentBetween() {
		Bundle received = withSpecificSenderAndRecipient(
				mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of()));
		Inbox inbox = new Inbox();
		inbox.setAutoReplyMessage("Postkassen er ubemandet indtil på mandag.");
		Mail reply = FhirMailReceiver.autoReplyMail(
				mapper.fromCareCommunicationToMail(received).mail(), inbox, createForwardingSender());

		MedcomLogService logService = mock(MedcomLogService.class);
		when(logService.getByEnvelopeIdentifierAndLetterIdentifier(any(), any())).thenReturn(Optional.of(new MedcomLog()));
		when(logService.messageOf(any())).thenReturn(fhirContext.newXmlParser().encodeResourceToString(received));
		MedcomMailboxConfiguration config = new MedcomMailboxConfiguration();
		config.setFhirEnabled(true);
		new MedcomSenderService(null, mapper, fhirContext, mock(S3Service.class), logService,
				mock(MailService.class), config, validationService, null, null).sendMessage(reply, createForwardingSender());

		assertThat(reply.getSpecificRecipient()).isEqualTo("Specifik afsender");
		assertThat(reply.getSpecificSender()).isEqualTo("Specifik Modtager, Visitator");
	}

	/** Send 3.3.4.10: den rolle forrige besked var stilet til, må ikke følge med når intet længere peger på den. */
	@Test
	void replyAndForwardCarryOnlyWhatTheyReferTo() {
		Bundle reply = mapper.fromMailToCareCommunicationReply(replyToOriginalSender(), createForwardingSender(), Map.of(),
				withSpecificSenderAndRecipient(mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of())));
		Mail forwardMail = createBasicMail();
		forwardMail.setRecipient(createThirdPartyRecipient());
		Bundle forward = mapper.fromMailToCareCommunicationForward(forwardMail, createForwardingSender(), Map.of(),
				withSpecificSenderAndRecipient(mapper.fromMailToCareCommunication(createBasicMail(), createSender(), Map.of())),
				Map.of());

		for (Bundle bundle : List.of(reply, forward)) {
			Set<String> referenced = bundle.getEntry().stream()
					.flatMap(entry -> fhirContext.newTerser().getAllPopulatedChildElementsOfType(
							entry.getResource(), org.hl7.fhir.r4.model.Reference.class).stream())
					.map(org.hl7.fhir.r4.model.Reference::getReference)
					.collect(Collectors.toSet());
			assertThat(bundle.getEntry().stream()
					.map(Bundle.BundleEntryComponent::getResource)
					.filter(resource -> !(resource instanceof MessageHeader) && !(resource instanceof Provenance))
					.map(resource -> resource.fhirType() + "/" + resource.getIdElement().getIdPart()))
					.allSatisfy(resource -> assertThat(referenced).contains(resource));
		}
	}

	// ── Helpers ─────────────────────────────────────────────────────────────

	private static final String SPECIFIC_SENDER_ID = "3ef2dbdc-d26c-4e87-bc17-3dc00f8cc08a";

	/** Beskeden som modparten sender den: et team som specifik afsender og en visitator hos os som specifik modtager. */
	private static Bundle withSpecificSenderAndRecipient(Bundle bundle) {
		MessageHeader header = resourcesIn(bundle, MessageHeader.class).getFirst();

		CareTeam team = new CareTeam();
		team.setId(SPECIFIC_SENDER_ID);
		team.getMeta().addProfile("http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-careteam");
		team.setText(narrative("Specifik afsender"));
		team.setName("Specifik afsender");
		team.addManagingOrganization(header.getSender().copy());

		Practitioner practitioner = new Practitioner();
		practitioner.setId("fbfb7537-4aa3-40d5-ae7b-1cfd4d136d37");
		practitioner.getMeta().addProfile("http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-practitioner");
		practitioner.setText(narrative("Specifik Modtager"));
		practitioner.addName().setFamily("Modtager").addGiven("Specifik");

		PractitionerRole role = new PractitionerRole();
		role.setId("30ea9d1c-7286-49f9-9879-3bf6ffff09a2");
		role.getMeta().addProfile("http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-practitionerrole");
		role.setText(narrative("Visitator"));
		role.setPractitioner(new org.hl7.fhir.r4.model.Reference("Practitioner/" + practitioner.getIdPart()));
		role.setOrganization(header.getDestinationFirstRep().getReceiver().copy());
		role.addCode().setText("Visitator");

		for (org.hl7.fhir.r4.model.Resource resource : List.of(team, practitioner, role)) {
			bundle.addEntry()
					.setFullUrl("http://os2korrespondance.dk/fhir/" + resource.fhirType() + "/" + resource.getIdPart())
					.setResource(resource);
		}
		Communication communication = resourcesIn(bundle, Communication.class).getFirst();
		communication.addExtension("http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-sender-extension",
				new org.hl7.fhir.r4.model.Reference("CareTeam/" + SPECIFIC_SENDER_ID));
		communication.addRecipient(new org.hl7.fhir.r4.model.Reference("PractitionerRole/" + role.getIdPart()));
		return bundle;
	}

	private static Narrative narrative(String text) {
		Narrative narrative = new Narrative().setStatus(Narrative.NarrativeStatus.GENERATED);
		narrative.setDivAsString("<div xmlns=\"http://www.w3.org/1999/xhtml\"><p>" + text + "</p></div>");
		return narrative;
	}

	/** Svaret fra den oprindelige modtager tilbage til den oprindelige afsender. */
	private static Mail replyToOriginalSender() {
		Sender originalSender = createSender();
		Recipient recipient = new Recipient();
		recipient.setEanIdentifier(originalSender.getEanIdentifier());
		recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
		recipient.setIdentifier(originalSender.getSorIdentifier());
		recipient.setFullOrganisationName(originalSender.getOrganisationName());
		recipient.setShortOrganisationName(originalSender.getOrganisationName());

		Mail reply = createBasicMail();
		reply.setContent("Svar til den specifikke afsender");
		reply.setRecipient(recipient);
		return reply;
	}

	private static <T extends org.hl7.fhir.r4.model.Resource> List<T> resourcesIn(Bundle bundle, Class<T> type) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(type::isInstance)
				.map(type::cast)
				.toList();
	}

	/**
	 * The same bundle addressed by {@code urn:uuid:} — as both fullUrl and internal reference — which
	 * is the shape this mapper produced before the move to absolute fullUrls. Rewriting the serialised
	 * form rather than the object graph keeps the test honest: what comes back is parsed exactly as a
	 * bundle arriving from another system would be.
	 */
	private static Bundle asUrnAddressed(Bundle bundle) {
		String xml = fhirContext.newXmlParser().encodeResourceToString(bundle)
				.replaceAll("value=\"http://os2korrespondance\\.dk/fhir/[A-Za-z]+/([^\"]+)\"", "value=\"urn:uuid:$1\"")
				.replaceAll("<reference value=\"[A-Za-z]+/([^\"]+)\"", "<reference value=\"urn:uuid:$1\"");
		return (Bundle) fhirContext.newXmlParser().parseResource(xml);
	}

	/** MedComs R-Tek-K har en PractitionerRole uden organization, som medcom-core 3.0 tillader og 4.0 ikke. */
	@Test
	void practitionerRoleWithoutOrganisation_validatesAgainstMedComProfile() throws Exception {
		String json = new String(FhirCareCommunicationValidationTest.class.getResourceAsStream(
				"/fixtures/carecommunication-receive/duplicate-first.json").readAllBytes(), StandardCharsets.UTF_8);

		assertErrorFree((Bundle) fhirContext.newJsonParser().parseResource(json));
	}

	private static void assertErrorFree(Bundle bundle) {
		List<String> errors = validationService.findErrors(bundle);
		assertThat(errors)
				.describedAs("Validation errors:%n%s", String.join("\n", errors))
				.isEmpty();
	}

	private static Mail createMailWithAttachment() {
		Mail mail = createBasicMail();
		Reference attachment = new Reference();
		attachment.setObjectIdentifier("attach-1");
		attachment.setReferenceType(ReferenceType.BIN);
		attachment.setFilename("bilag.pdf");
		attachment.setMail(mail);
		mail.setReferences(new ArrayList<>(List.of(attachment)));
		return mail;
	}

	/**
	 * Adds an Encounter of the shape MedCom's own episodeOfCare examples use, and points the message at
	 * it. Our mapper never originates one — an episode link arrives from the other party — so a test
	 * about carrying it forward has to put it there first.
	 */
	private static String addCareEpisodeTo(Bundle bundle) {
		org.hl7.fhir.r4.model.Patient patient = bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(org.hl7.fhir.r4.model.Patient.class::isInstance)
				.map(org.hl7.fhir.r4.model.Patient.class::cast)
				.findFirst()
				.orElseThrow();

		String id = "ede7ee60-4541-438c-922d-1898a14fa3b1";
		Encounter encounter = new Encounter();
		encounter.setId(id);
		encounter.getMeta().addProfile("http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-encounter");
		encounter.getText().setStatus(Narrative.NarrativeStatus.GENERATED)
				.setDivAsString("<div xmlns=\"http://www.w3.org/1999/xhtml\"><p>Encounter " + id + "</p></div>");
		encounter.setStatus(Encounter.EncounterStatus.FINISHED);
		encounter.setClass_(new Coding("http://terminology.hl7.org/CodeSystem/v3-ActCode", "IMP", null));
		encounter.setSubject(new org.hl7.fhir.r4.model.Reference(
				"Patient/" + patient.getIdElement().getIdPart()));
		encounter.addEpisodeOfCare(new org.hl7.fhir.r4.model.Reference().setIdentifier(
				new org.hl7.fhir.r4.model.Identifier()
						.setSystem("https://sor2.sum.dsdn.dk/#id=328081000016004")
						.setValue("urn:uuid:39e3e169-9ece-4ba4-bd24-2e0fbeebc333")));

		bundle.addEntry()
				.setFullUrl("http://os2korrespondance.dk/fhir/Encounter/" + id)
				.setResource(encounter);

		bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Communication.class::isInstance)
				.map(Communication.class::cast)
				.findFirst()
				.orElseThrow()
				.setEncounter(new org.hl7.fhir.r4.model.Reference("Encounter/" + id));
		return id;
	}

	// ── Test data ───────────────────────────────────────────────────────────

	private static Mail createBasicMail() {
		Mail mail = new Mail();
		mail.setSubject("Et emne");
		mail.setContent("Beskedtekst til validering.");
		mail.setHighPriority(false);
		mail.setFolder(Folder.SENT);
		mail.setDraft(false);
		mail.setRecipient(createRecipient());
		mail.setPatient(createPatient());
		mail.setReferences(new ArrayList<>());
		mail.setAuthorName("Anna Larsen");
		mail.setAuthorRole(PractitionerRoleCode.SYGEPLEJERSKE);
		mail.setAuthorPhone("12345678");
		return mail;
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
		patient.setCpr("2509479989");
		patient.setName("Bruno Elmer");
		patient.setAlternativeIdentifier(false);
		patient.setEpisodeOfCareStatusCode(EpisodeOfCareStatusCode.inaktiv);
		return patient;
	}

	private static Sender createSender() {
		Sender sender = new Sender();
		sender.setEanIdentifier("5790000209354");
		sender.setIdentifierCode(IdentifierCode.lokationsnummer);
		sender.setIdentifier("265161000016000");
		sender.setOrganisationName("Hjerteafdelingen på Herlev og Gentofte hospital");
		return sender;
	}

	/** The original recipient, now acting as the forwarder. */
	private static Sender createForwardingSender() {
		Sender sender = new Sender();
		sender.setEanIdentifier("5790001348120");
		sender.setIdentifierCode(IdentifierCode.lokationsnummer);
		sender.setIdentifier("953741000016009");
		sender.setOrganisationName("Plejecenter Herlev");
		return sender;
	}

	private static Recipient createThirdPartyRecipient() {
		Recipient recipient = new Recipient();
		recipient.setEanIdentifier("5790002408496");
		recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
		recipient.setIdentifier("1017421000016003");
		recipient.setShortOrganisationName("2100 Lægehuset Østerbro");
		recipient.setFullOrganisationName("2100 Lægehuset Østerbro");
		return recipient;
	}

	private static Recipient createRecipient() {
		Recipient recipient = new Recipient();
		recipient.setEanIdentifier("5790001348120");
		recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
		recipient.setIdentifier("953741000016009");
		recipient.setShortOrganisationName("Plejecenter Herlev");
		recipient.setFullOrganisationName("Plejecenter Herlev");
		return recipient;
	}

}
