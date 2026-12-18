package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MailPayload;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import dk.digitalidentity.medcommailbox.model.entity.enums.CareCommunicationCategory;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.MessageKind;
import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReferenceType;
import dk.digitalidentity.medcommailbox.service.RecipientService;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Attachment;
import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.CareTeam;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Communication;
import org.hl7.fhir.r4.model.ContactPoint;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.HumanName;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.MessageHeader;
import org.hl7.fhir.r4.model.Organization;
import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.PractitionerRole;
import org.hl7.fhir.r4.model.Provenance;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.ResourceType;
import org.hl7.fhir.r4.model.StringType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.UUID;

@Slf4j
@Component
public class FhirCareCommunicationMapper extends AbstractFhirMapper {
	private static final String SOR_ENDPOINT = "https://sor2.sum.dsdn.dk/#id=";

	// MedComs tidsstempler aflæses i dansk tid; den må ikke afhænge af JVM'ens standardzone.
	private static final ZoneId DANSK_TID = ZoneId.of("Europe/Copenhagen");

	private static final String SYSTEM_CPR = "urn:oid:1.2.208.176.1.2";
	private static final String SYSTEM_ECPR = "urn:oid:1.2.208.176.1.6.1.1";
	private static final String SYSTEM_DECPR = "urn:oid:1.2.208.176.1.6.1.3";
	private static final String SYSTEM_CATEGORY = "http://medcomfhir.dk/ig/terminology/CodeSystem/medcom-careCommunication-categoryCodes";
	private static final String SYSTEM_PRACTITIONER_ROLE = "http://medcomfhir.dk/ig/terminology/CodeSystem/medcom-core-PractitionerRolesSKSadministrativ";
	private static final String SYSTEM_PRACTITIONER_ROLE_AUT = "http://medcomfhir.dk/ig/terminology/CodeSystem/medcom-core-PractitionerRolesAutorisationsregistret";
	private static final String PROFILE_MESSAGE = "http://medcomfhir.dk/ig/carecommunication/StructureDefinition/medcom-careCommunication-message";
	private static final String PROFILE_MESSAGE_HEADER = "http://medcomfhir.dk/ig/carecommunication/StructureDefinition/medcom-careCommunication-messageHeader";
	private static final String PROFILE_COMMUNICATION = "http://medcomfhir.dk/ig/carecommunication/StructureDefinition/medcom-careCommunication-communication";
	private static final String PROFILE_PATIENT = "http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-patient";
	private static final String PROFILE_CC_PROVENANCE = "http://medcomfhir.dk/ig/carecommunication/StructureDefinition/medcom-careCommunication-provenance";
	private static final String PROFILE_PRACTITIONER_ROLE = "http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-practitionerrole";
	private static final String PROFILE_PRACTITIONER = "http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-practitioner";

	private static final String EXT_DATETIME = "http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-datetime-extension";
	private static final String EXT_IDENTIFIER = "http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-identifier-extension";
	private static final String EXT_PRACTITIONER = "http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-practitioner-extension";
	private static final String EXT_CONTACT = "http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-contact-extension";
	private static final String EXT_SENDER = "http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-sender-extension";

	private static final String MESSAGE_DEFINITION = "http://medcomfhir.dk/ig/messagedefinitions/MessageDefinition/MedComCareCommunicationMessageDefinition|5.0";
	private static final String EVENT_CODE = "care-communication-message";

	private final Function<String, Optional<String>> sorUnitNames;

	@Autowired
	public FhirCareCommunicationMapper(FhirContext fhirContext, RecipientService recipientService) {
		super(fhirContext);
		this.sorUnitNames = recipientService::findSorUnitName;
	}

	/** Uden SOR-opslag; til tests der ikke har en database. */
	public FhirCareCommunicationMapper(FhirContext fhirContext) {
		this(fhirContext, sorId -> Optional.empty());
	}

	FhirCareCommunicationMapper(FhirContext fhirContext, Function<String, Optional<String>> sorUnitNames) {
		super(fhirContext);
		this.sorUnitNames = sorUnitNames;
	}

	public record IncomingCareCommunication(Mail mail, Map<String, byte[]> attachmentData) {}

	// ── Outgoing: Mail → FHIR Bundle ────────────────────────────────────────

	public Bundle fromMailToCareCommunication(Mail mail, Sender sender, Map<String, byte[]> attachmentData) {
		ZonedDateTime now = ZonedDateTime.now(DANSK_TID);
		Date timestamp = Date.from(now.toInstant());

		String messageHeaderId = UUID.randomUUID().toString();
		String communicationId = UUID.randomUUID().toString();
		String patientId = UUID.randomUUID().toString();
		String practitionerRoleId = UUID.randomUUID().toString();
		String practitionerId = UUID.randomUUID().toString();
		String senderOrgId = UUID.randomUUID().toString();
		String receiverOrgId = UUID.randomUUID().toString();
		String provenanceId = UUID.randomUUID().toString();
		String payloadIdentifier = "urn:uuid:" + UUID.randomUUID();
		String communicationIdentifier = mail.getConversationId() != null
				? mail.getConversationId()
				: "urn:uuid:" + UUID.randomUUID();

		Organization senderOrg = buildOrganization(senderOrgId, sender.getEanIdentifier(), sender.getSorIdentifier(), sender.getOrganisationName());
		Organization receiverOrg = buildOrganization(receiverOrgId, mail.getRecipient().getEanIdentifier(), mail.getRecipient().getSorIdentifier(), mail.getRecipient().getFullOrganisationName());
		org.hl7.fhir.r4.model.Patient fhirPatient = buildPatient(patientId, mail.getPatient());
		Practitioner practitioner = buildPractitioner(practitionerId, mail);
		PractitionerRole practitionerRole = buildPractitionerRole(practitionerRoleId, practitionerId, senderOrgId, mail);
		Communication communication = buildCommunication(communicationId, communicationIdentifier, patientId, practitionerRoleId, senderOrgId, payloadIdentifier, mail, timestamp);

		List<String> attachmentIds = addAttachmentPayloads(communication, mail, attachmentData, senderOrgId, timestamp);

		MessageHeader messageHeader = buildMessageHeader(messageHeaderId, communicationId, senderOrgId, receiverOrgId, sender.getSorIdentifier(), mail.getRecipient().getSorIdentifier());
		Provenance provenance = buildProvenance(provenanceId, messageHeaderId, senderOrgId,
				concat(payloadIdentifier, attachmentIds), timestamp);

		Bundle bundle = new Bundle();
		bundle.setId(UUID.randomUUID().toString());
		bundle.getMeta().addProfile(PROFILE_MESSAGE);
		bundle.setType(Bundle.BundleType.MESSAGE);
		bundle.setTimestamp(timestamp);

		addEntry(bundle, messageHeaderId, messageHeader);
		addEntry(bundle, patientId, fhirPatient);
		addEntry(bundle, communicationId, communication);
		addEntry(bundle, practitionerRoleId, practitionerRole);
		addEntry(bundle, practitionerId, practitioner);
		addEntry(bundle, receiverOrgId, receiverOrg);
		addEntry(bundle, senderOrgId, senderOrg);
		addEntry(bundle, provenanceId, provenance);

		mergeOrganizationsByGln(bundle);
		normalizeInternalReferences(bundle);
		addNarratives(bundle);
		return bundle;
	}

	/** MR7.R: en gensendt besked får ny envelopeid og nye tidsstempler, men er stadig den samme besked. */
	public void prepareResend(Bundle bundle) {
		Date now = Date.from(ZonedDateTime.now(DANSK_TID).toInstant());
		bundle.setId(UUID.randomUUID().toString());
		bundle.setTimestamp(now);
		ownProvenance(bundle).ifPresent(provenance -> {
			provenance.setOccurred(new DateTimeType(now));
			provenance.setRecorded(now);
			provenance.setText(narrativeFor(provenance));
		});
	}

	/** En tråd der er svaret på eller videresendt bærer hele historikken; kun ét trin er vores eget. */
	private Optional<Provenance> ownProvenance(Bundle bundle) {
		String messageHeaderId = findResources(bundle, MessageHeader.class).stream()
				.findFirst()
				.map(AbstractFhirMapper::logicalId)
				.orElse(null);
		List<Provenance> provenances = findResources(bundle, Provenance.class);
		return provenances.stream()
				.filter(provenance -> messageHeaderId != null && provenance.getTarget().stream()
						.anyMatch(target -> messageHeaderId.equals(logicalId(target.getReference()))))
				.findFirst()
				.or(() -> provenances.stream().findFirst());
	}

	public Bundle fromMailToCareCommunicationReply(Mail mail, Sender sender,
			Map<String, byte[]> attachmentData, Bundle previousBundle) {

		// Extract historical resources
		MessageHeader previousHeader = findResource(previousBundle, MessageHeader.class);
		Communication previousComm = findResource(previousBundle, Communication.class);
		org.hl7.fhir.r4.model.Patient previousPatient =
				findResource(previousBundle, org.hl7.fhir.r4.model.Patient.class);
		List<Provenance> previousProvenances = findResources(previousBundle, Provenance.class);

		ZonedDateTime now = ZonedDateTime.now(DANSK_TID);
		Date timestamp = Date.from(now.toInstant());

		// Reuse UUIDs where the organisation already exists in history
		String senderOrgId = findOrganizationIdByEan(previousBundle, sender.getEanIdentifier())
				.orElse(UUID.randomUUID().toString());
		String receiverOrgId = findOrganizationIdByEan(previousBundle, mail.getRecipient().getEanIdentifier())
				.orElse(UUID.randomUUID().toString());
		String patientId = logicalId(previousPatient);

		// New UUIDs for the current reply
		String messageHeaderId = UUID.randomUUID().toString();
		String communicationId = UUID.randomUUID().toString();
		Author author = authorOf(mail, senderOrgId, sender.getEanIdentifier(), previousBundle);
		String practitionerRoleId = logicalId(author.role());
		String provenanceId = UUID.randomUUID().toString();
		String payloadIdentifier = "urn:uuid:" + UUID.randomUUID();

		// Communication.identifier is reused from the previous bundle (conversation thread)
		String communicationIdentifier = previousComm.getIdentifierFirstRep().getValue();
		boolean ownMessage = senderOrgId.equals(logicalId(previousHeader.getSender().getReference()));

		// Build the Communication with historical payloads + new payload
		Communication communication = buildReplyCommunication(communicationId, communicationIdentifier,
				patientId, practitionerRoleId, senderOrgId, payloadIdentifier,
				mail, timestamp, previousComm,
				specificRecipientOfReply(previousComm, ownMessage), specificSenderOfReply(previousComm, ownMessage));
		List<String> attachmentIds = addAttachmentPayloads(communication, mail, attachmentData, senderOrgId, timestamp);

		// Reused Organisations (either from history or newly created)
		Organization senderOrg = findOrganizationIdByEan(previousBundle, sender.getEanIdentifier())
				.flatMap(id -> findResources(previousBundle, Organization.class).stream()
						.filter(o -> logicalId(o).equals(id)).findFirst())
				.orElseGet(() -> buildOrganization(senderOrgId, sender.getEanIdentifier(),
						sender.getSorIdentifier(), sender.getOrganisationName()));
		Organization receiverOrg = findOrganizationIdByEan(previousBundle, mail.getRecipient().getEanIdentifier())
				.flatMap(id -> findResources(previousBundle, Organization.class).stream()
						.filter(o -> logicalId(o).equals(id)).findFirst())
				.orElseGet(() -> buildOrganization(receiverOrgId, mail.getRecipient().getEanIdentifier(),
						mail.getRecipient().getSorIdentifier(), mail.getRecipient().getFullOrganisationName()));
		// New resources
		MessageHeader messageHeader = buildMessageHeader(messageHeaderId, communicationId,
				senderOrgId, receiverOrgId, sender.getSorIdentifier(), mail.getRecipient().getSorIdentifier());
		Provenance newProvenance = buildReplyProvenance(provenanceId, messageHeaderId, senderOrgId,
				concat(payloadIdentifier, attachmentIds), timestamp, logicalId(previousHeader));

		// Build bundle
		Bundle bundle = new Bundle();
		bundle.setId(UUID.randomUUID().toString());
		bundle.getMeta().addProfile(PROFILE_MESSAGE);
		bundle.setType(Bundle.BundleType.MESSAGE);
		bundle.setTimestamp(timestamp);

		addEntry(bundle, messageHeaderId, messageHeader);
		addCarriedOverEntry(bundle, previousPatient);
		addEntry(bundle, communicationId, communication);
		addAuthorEntries(bundle, author);

		addOrganizationEntry(bundle, senderOrg);
		addOrganizationEntry(bundle, receiverOrg);

		// All previous Provenances + new
		previousProvenances.forEach(provenance -> addCarriedOverEntry(bundle, provenance));
		addEntry(bundle, provenanceId, newProvenance);

		carryOverReferencedResources(bundle, previousBundle);
		mergeOrganizationsByGln(bundle);
		normalizeInternalReferences(bundle);
		addNarratives(bundle);
		return bundle;
	}

	/** Modpartens specifikke afsender, eller den vi selv skrev til når vi svarer på egen besked (Send 3.3.4.4). */
	private static Optional<org.hl7.fhir.r4.model.Reference> specificRecipientOfReply(Communication previousComm, boolean ownMessage) {
		return (ownMessage ? specificRecipientOf(previousComm) : specificSenderOf(previousComm))
				.map(org.hl7.fhir.r4.model.Reference::copy);
	}

	/** Den hos os modparten skrev til, eller vores egen specifikke afsender når vi svarer på egen besked (ITB cc-technical-05). */
	private static Optional<org.hl7.fhir.r4.model.Reference> specificSenderOfReply(Communication previousComm, boolean ownMessage) {
		return (ownMessage ? specificSenderOf(previousComm) : specificRecipientOf(previousComm))
				.map(org.hl7.fhir.r4.model.Reference::copy);
	}

	private static Optional<org.hl7.fhir.r4.model.Reference> specificRecipientOf(Communication communication) {
		return communication.hasRecipient() ? Optional.of(communication.getRecipientFirstRep()) : Optional.empty();
	}

	private static Optional<org.hl7.fhir.r4.model.Reference> specificSenderOf(Communication communication) {
		Extension extension = communication.getExtensionByUrl(EXT_SENDER);
		return extension != null && extension.getValue() instanceof org.hl7.fhir.r4.model.Reference reference
				? Optional.of(reference)
				: Optional.empty();
	}

	public Bundle fromMailToCareCommunicationForward(Mail mail, Sender sender,
			Map<String, byte[]> newAttachmentData, Bundle previousBundle,
			Map<String, byte[]> historicalAttachmentDataByPayload) {

		// Extract historical resources
		MessageHeader previousHeader = findResource(previousBundle, MessageHeader.class);
		Communication previousComm = findResource(previousBundle, Communication.class);
		org.hl7.fhir.r4.model.Patient previousPatient =
				findResource(previousBundle, org.hl7.fhir.r4.model.Patient.class);
		List<Provenance> previousProvenances = findResources(previousBundle, Provenance.class);

		ZonedDateTime now = ZonedDateTime.now(DANSK_TID);
		Date timestamp = Date.from(now.toInstant());

		// Sender reused from history; receiver is a new party not in the thread
		String senderOrgId = findOrganizationIdByEan(previousBundle, sender.getEanIdentifier())
				.orElse(UUID.randomUUID().toString());
		String receiverOrgId = UUID.randomUUID().toString();
		String patientId = logicalId(previousPatient);

		String messageHeaderId = UUID.randomUUID().toString();
		String communicationId = UUID.randomUUID().toString();
		String provenanceId = UUID.randomUUID().toString();
		// New conversation — fresh Communication.identifier
		String communicationIdentifier = "urn:uuid:" + UUID.randomUUID();

		// If the forwarder wrote a note, append it as a new payload
		boolean addNewPayload = mail.getContent() != null && !mail.getContent().isBlank();
		Author author = addNewPayload ? authorOf(mail, senderOrgId, sender.getEanIdentifier(), previousBundle) : null;
		String newPractitionerRoleId = addNewPayload ? logicalId(author.role()) : null;
		String newPayloadIdentifier = "urn:uuid:" + UUID.randomUUID();

		Communication communication = buildForwardCommunication(communicationId, communicationIdentifier,
				patientId, mail, timestamp, previousComm, historicalAttachmentDataByPayload,
				newPractitionerRoleId, senderOrgId,
				addNewPayload ? newPayloadIdentifier : null);

		List<String> attachmentIdentifiers = addAttachmentPayloads(communication, mail, newAttachmentData,
				senderOrgId, timestamp);

		MessageHeader messageHeader = buildMessageHeader(messageHeaderId, communicationId,
				senderOrgId, receiverOrgId, sender.getSorIdentifier(), mail.getRecipient().getSorIdentifier());
		// Provenance navngiver de afsnit netop dette trin tilføjede — teksten, hvis der blev
		// skrevet en, og hvert nyt bilag.
		Provenance newProvenance = buildForwardProvenance(provenanceId, messageHeaderId, senderOrgId,
				concat(addNewPayload ? newPayloadIdentifier : null, attachmentIdentifiers),
				timestamp, logicalId(previousHeader));

		Organization senderOrg = findOrganizationIdByEan(previousBundle, sender.getEanIdentifier())
				.flatMap(id -> findResources(previousBundle, Organization.class).stream()
						.filter(o -> logicalId(o).equals(id)).findFirst())
				.orElseGet(() -> buildOrganization(senderOrgId, sender.getEanIdentifier(),
						sender.getSorIdentifier(), sender.getOrganisationName()));
		Organization receiverOrg = buildOrganization(receiverOrgId, mail.getRecipient().getEanIdentifier(),
				mail.getRecipient().getSorIdentifier(), mail.getRecipient().getFullOrganisationName());

		Bundle bundle = new Bundle();
		bundle.setId(UUID.randomUUID().toString());
		bundle.getMeta().addProfile(PROFILE_MESSAGE);
		bundle.setType(Bundle.BundleType.MESSAGE);
		bundle.setTimestamp(timestamp);

		addEntry(bundle, messageHeaderId, messageHeader);
		addCarriedOverEntry(bundle, previousPatient);
		addEntry(bundle, communicationId, communication);

		if (addNewPayload) {
			addAuthorEntries(bundle, author);
		}

		addOrganizationEntry(bundle, senderOrg);
		addOrganizationEntry(bundle, receiverOrg);

		// The thread's history plus this step. Send protocol 3.4.3.4 asks for "the previous Provenance
		// instances and a new instance of Provenance", and MedCom's own forward example carries both.
		// Their targets point at MessageHeaders outside this bundle, which the example does too.
		previousProvenances.forEach(provenance -> addCarriedOverEntry(bundle, provenance));
		addEntry(bundle, provenanceId, newProvenance);

		carryOverReferencedResources(bundle, previousBundle);
		mergeOrganizationsByGln(bundle);
		normalizeInternalReferences(bundle);
		addNarratives(bundle);
		return bundle;
	}

	/** Kun det den nye bundle peger på, følger med fra forrige besked; en ureferet ressource er ikke tilladt (Send 3.3.4.10). */
	private void carryOverReferencedResources(Bundle bundle, Bundle previousBundle) {
		// En besked har én af hver, og et svars Provenance peger på den MessageHeader der bliver i den anden besked.
		List<Resource> candidates = previousBundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Objects::nonNull)
				.filter(resource -> !(resource instanceof MessageHeader) && !(resource instanceof Communication))
				.toList();

		boolean added = true;
		while (added) {
			added = false;
			Set<String> present = logicalIdsIn(bundle);
			List<org.hl7.fhir.r4.model.Reference> references = referencesIn(bundle);
			for (Resource candidate : candidates) {
				if (!present.contains(logicalId(candidate))
						&& references.stream().anyMatch(reference -> pointsAt(reference, candidate))) {
					addCarriedOverEntry(bundle, candidate);
					present.add(logicalId(candidate));
					added = true;
				}
			}
		}
	}

	/** Samme lokationsnummer er samme organisation og skal være én ressource, også når vi skriver til os selv (Send 3.4.1.18). */
	private void mergeOrganizationsByGln(Bundle bundle) {
		String senderId = logicalId(findResource(bundle, MessageHeader.class).getSender().getReference());
		Map<String, String> keptByGln = new HashMap<>();
		Map<String, String> replacedBy = new HashMap<>();
		findResources(bundle, Organization.class).stream()
				.sorted(Comparator.comparing((Organization org) -> !logicalId(org).equals(senderId)))
				.forEach(org -> org.getIdentifier().stream()
						.filter(id -> SYSTEM_GLN.equals(id.getSystem()) && id.hasValue())
						.findFirst()
						.ifPresent(gln -> {
							String kept = keptByGln.putIfAbsent(gln.getValue(), logicalId(org));
							if (kept != null) {
								replacedBy.put(logicalId(org), kept);
							}
						}));
		if (!replacedBy.isEmpty()) {
			bundle.getEntry().removeIf(entry -> entry.getResource() instanceof Organization org && replacedBy.containsKey(logicalId(org)));
			for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
				for (org.hl7.fhir.r4.model.Reference reference : fhirContext.newTerser()
						.getAllPopulatedChildElementsOfType(entry.getResource(), org.hl7.fhir.r4.model.Reference.class)) {
					String value = reference.getReference();
					String kept = value != null ? replacedBy.get(logicalId(value)) : null;
					if (kept != null && sameTypeOrUntyped(value, "Organization")) {
						reference.setReference("Organization/" + kept);
						// En overført ressources narrativ nævner den fjernede organisation.
						if (entry.getResource() instanceof org.hl7.fhir.r4.model.DomainResource resource) {
							resource.setText(null);
						}
					}
				}
			}
		}
		alignEndpointsWithOrganisations(bundle);
	}

	/** En organisation fra tråden bærer den SOR-kode modparten brugte, som kan være en anden end vores eller modtagerlistens. */
	private void alignEndpointsWithOrganisations(Bundle bundle) {
		MessageHeader header = findResource(bundle, MessageHeader.class);
		sorOf(bundle, header.getSender()).ifPresent(sor -> header.getSource().setEndpoint(SOR_ENDPOINT + sor));
		MessageHeader.MessageDestinationComponent destination = header.getDestinationFirstRep();
		sorOf(bundle, destination.getReceiver()).ifPresent(sor -> destination.setEndpoint(SOR_ENDPOINT + sor));
	}

	private Optional<String> sorOf(Bundle bundle, org.hl7.fhir.r4.model.Reference organisation) {
		return findReferenced(bundle, organisation, Organization.class)
				.flatMap(org -> org.getIdentifier().stream()
						.filter(id -> SYSTEM_SOR.equals(id.getSystem()) && id.hasValue())
						.findFirst())
				.map(Identifier::getValue);
	}

	private static boolean pointsAt(org.hl7.fhir.r4.model.Reference reference, Resource resource) {
		String value = reference.getReference();
		return logicalId(resource).equals(logicalId(value)) && sameTypeOrUntyped(value, resource.fhirType());
	}

	private record Author(PractitionerRole role, Practitioner practitioner) {}

	/** Samme navn og rolle hos os er samme person og skal være trådens PractitionerRole og Practitioner (Send 3.3.7.8). */
	private Author authorOf(Mail mail, String senderOrgId, String senderEan, Bundle previousBundle) {
		String practitionerId = UUID.randomUUID().toString();
		Practitioner practitioner = buildPractitioner(practitionerId, mail);
		PractitionerRole role = buildPractitionerRole(UUID.randomUUID().toString(), practitionerId, senderOrgId, mail);
		String name = formatPractitionerName(practitioner);
		return findResources(previousBundle, PractitionerRole.class).stream()
				// På lokationsnummer: en ældre tråd kan have to kopier af vores organisation.
				.filter(existing -> findReferenced(previousBundle, existing.getOrganization(), Organization.class).stream()
						.flatMap(org -> org.getIdentifier().stream())
						.anyMatch(id -> SYSTEM_GLN.equals(id.getSystem()) && id.hasValue() && id.getValue().equals(senderEan)))
				.filter(existing -> Base.compareDeep(existing.getCode(), role.getCode(), false))
				.flatMap(existing -> findReferenced(previousBundle, existing.getPractitioner(), Practitioner.class)
						.filter(candidate -> name.equals(formatPractitionerName(candidate)))
						.map(candidate -> new Author(existing, candidate))
						.stream())
				.findFirst()
				.orElse(new Author(role, practitioner));
	}

	private void addAuthorEntries(Bundle bundle, Author author) {
		addCarriedOverEntry(bundle, author.role());
		addCarriedOverEntry(bundle, author.practitioner());
	}

	/**
	 * Adds an Organization unless the bundle already holds it.
	 * <p>
	 * Sender, receiver and the thread's own organisations overlap freely — a forwarder is usually
	 * already a party — and asking the bundle is the one answer that cannot drift out of step with
	 * what is actually in it.
	 * <p>
	 * The instance may belong to the previous message, so it is carried over rather than added
	 * outright; {@link #addCarriedOverEntry} copying a resource we built ourselves costs nothing.
	 */
	private void addOrganizationEntry(Bundle bundle, Organization org) {
		if (!logicalIdsIn(bundle).contains(logicalId(org))) {
			addCarriedOverEntry(bundle, org);
		}
	}

	// ── Incoming: FHIR Bundle → Mail ────────────────────────────────────────

	public IncomingCareCommunication fromCareCommunicationToMail(Bundle bundle) {
		MessageHeader messageHeader = findResource(bundle, MessageHeader.class);
		Communication communication = findResource(bundle, Communication.class);
		Organization senderOrg = resolveReference(bundle, messageHeader.getSender(), Organization.class);
		Organization receiverOrg = resolveReference(bundle, messageHeader.getDestinationFirstRep().getReceiver(), Organization.class);
		org.hl7.fhir.r4.model.Patient fhirPatient = resolveReference(bundle, communication.getSubject(), org.hl7.fhir.r4.model.Patient.class);

		Mail mail = new Mail();
		mail.setFolder(Folder.INBOX);
		mail.setDraft(false);
		mail.setRead(false);
		mail.setCreated(LocalDateTime.now(DANSK_TID));
		mail.setReceived(LocalDateTime.now(DANSK_TID));
		mail.setEnvelopeIdentifier(logicalId(bundle));
		mail.setLetterIdentifier(logicalId(communication));
		mail.setMessageKind(messageKind(bundle));
		mail.setPatient(parsePatient(fhirPatient));
		mail.setSender(parseOrganization(senderOrg));
		mail.setRecipient(parseOrganization(receiverOrg));

		// topic er valgfri i profilen. Gemmes tomt frem for med en faldback, så et svar ikke sender
		// et emne MedCom aldrig har haft; brugerfladen skriver "Intet emne" hvor der ikke står noget.
		mail.setSubject(communication.hasTopic() && communication.getTopic().hasText()
				? communication.getTopic().getText()
				: "");

		if (communication.hasCategory()) {
			Coding categoryCoding = communication.getCategoryFirstRep().getCodingFirstRep();
			if (categoryCoding.hasCode()) {
				CareCommunicationCategory category = CareCommunicationCategory.fromCode(categoryCoding.getCode());
				mail.setCategory(category != null ? category : CareCommunicationCategory.OTHER);
			}
		}

		if (communication.hasPriority() && communication.getPriority() == Communication.CommunicationPriority.ASAP) {
			mail.setHighPriority(true);
		}

		if (communication.hasIdentifier()) {
			mail.setConversationId(communication.getIdentifierFirstRep().getValue());
		}

		mail.setSpecificSender(specificSenderOf(bundle));
		mail.setSpecificRecipient(specificRecipientOf(bundle));

		// Walk payloads once: build MailPayload rows for all, remember which is the latest text payload
		List<Communication.CommunicationPayloadComponent> payloads = communication.getPayload();
		int latestTextIndex = findLatestTextPayloadIndex(payloads);

		for (int i = 0; i < payloads.size(); i++) {
			Communication.CommunicationPayloadComponent payload = payloads.get(i);
			MailPayload mp = buildMailPayloadFromFhir(payload, bundle);
			mp.setSortOrder(i);
			mp.setMail(mail);
			mail.getPayloads().add(mp);
		}

		// Set the "current message" fields from the latest text payload
		Map<String, byte[]> incomingAttachmentData = new HashMap<>();
		List<Reference> references = new ArrayList<>();

		if (latestTextIndex >= 0) {
			Communication.CommunicationPayloadComponent latest = payloads.get(latestTextIndex);
			mail.setContent(plainTextToHtml(latest.getContentStringType().getValue()));
			applyAuthorInfoFromPayload(mail, latest, bundle);
		} else {
			mail.setContent("");
		}

		// Attachments: those the message actually delivers, either as bytes or as a link. In
		// multi-payload bundles the historical ones carry neither — they come as metadata only, since
		// the recipient already has them — and those are the ones to skip.
		for (Communication.CommunicationPayloadComponent payload : payloads) {
			if (!payload.hasContentAttachment()) {
				continue;
			}
			Attachment attachment = payload.getContentAttachment();
			Reference ref = new Reference();
			ref.setMail(mail);
			ref.setObjectIdentifier(UUID.randomUUID().toString());

			if (attachment.hasData()) {
				ref.setReferenceType(ReferenceType.BIN);
				ref.setFilename(attachment.getTitle());
				byte[] decoded = attachment.getData();
				ref.setObjectOriginalSize((long) decoded.length);
				incomingAttachmentData.put(ref.getObjectIdentifier(), decoded);
				if (attachment.hasContentType()) {
					ref.setObjectExtensionCode(extensionFromMimeType(attachment.getContentType()));
				}
			}
			else if (attachment.hasUrl()) {
				ref.setReferenceType(ReferenceType.URL);
				ref.setReferenceUrl(attachment.getUrl());
				ref.setReferenceDescription(attachment.getTitle());
				ref.setFilename(attachment.getTitle());   // knytter afsnittet til fillisten
			}
			else {
				continue;   // historical attachment, already held by the recipient
			}
			if (attachment.hasCreation()) {
				ref.setCreated(LocalDateTime.ofInstant(attachment.getCreation().toInstant(),
						DANSK_TID));
			}
			references.add(ref);
		}

		mail.setReferences(references);
		return new IncomingCareCommunication(mail, incomingAttachmentData);
	}

	private int findLatestTextPayloadIndex(List<Communication.CommunicationPayloadComponent> payloads) {
		for (int i = payloads.size() - 1; i >= 0; i--) {
			if (payloads.get(i).hasContentStringType()) {
				return i;
			}
		}
		return -1;
	}

	/** Trådnøglen i en bundle vi selv har bygget. */
	public String conversationIdOf(Bundle bundle) {
		Communication communication = findResource(bundle, Communication.class);
		return communication != null && communication.hasIdentifier()
				? communication.getIdentifierFirstRep().getValue()
				: null;
	}

	/** Communication.extension:sender, som brugeren skal kunne læse den. */
	public String specificSenderOf(Bundle bundle) {
		return specificSenderOf(findResource(bundle, Communication.class))
				.map(sender -> describeParty(bundle, sender))
				.orElse(null);
	}

	/** Communication.recipient, som brugeren skal kunne læse den. */
	public String specificRecipientOf(Bundle bundle) {
		Communication communication = findResource(bundle, Communication.class);
		return communication != null && communication.hasRecipient()
				? describeParty(bundle, communication.getRecipientFirstRep())
				: null;
	}

	/**
	 * Afsnittene i en bundle vi selv har bygget, så en afsendt besked kan indgå i tråden på lige
	 * fod med de modtagne. Rækkefølgen er bundlens egen.
	 */
	public List<MailPayload> payloadsFrom(Bundle bundle) {
		Communication communication = findResource(bundle, Communication.class);
		if (communication == null) {
			return List.of();
		}
		List<MailPayload> payloads = new ArrayList<>();
		List<Communication.CommunicationPayloadComponent> components = communication.getPayload();
		for (int i = 0; i < components.size(); i++) {
			MailPayload payload = buildMailPayloadFromFhir(components.get(i), bundle);
			payload.setSortOrder(i);
			payloads.add(payload);
		}
		return payloads;
	}

	private MailPayload buildMailPayloadFromFhir(Communication.CommunicationPayloadComponent payload, Bundle bundle) {
		MailPayload mp = new MailPayload();

		// Datetime
		Extension dateExt = payload.getExtensionByUrl(EXT_DATETIME);
		if (dateExt != null && dateExt.getValue() instanceof DateTimeType dt && dt.getValue() != null) {
			mp.setSentAt(LocalDateTime.ofInstant(dt.getValue().toInstant(), DANSK_TID));
		}

		// Afsnittets identifikator følger med gennem hele tråden og er derfor nøglen til at
		// vise det én gang, selv om hver besked i tråden bærer sin egen kopi af teksten.
		Extension idExt = payload.getExtensionByUrl(EXT_IDENTIFIER);
		if (idExt != null && idExt.getValue() instanceof Identifier id && id.hasValue()) {
			mp.setIdentifier(id.getValue());
		}

		// Content / attachment
		if (payload.hasContentStringType()) {
			mp.setContent(plainTextToHtml(payload.getContentStringType().getValue()));
		} else if (payload.hasContentAttachment()) {
			Attachment att = payload.getContentAttachment();
			mp.setAttachmentIncluded(att.hasData());
			mp.setAttachmentTitle(att.getTitle());
			if (att.hasUrl()) {
				mp.setAttachmentUrl(att.getUrl());
			}
			if (att.hasCreation()) {
				mp.setAttachmentCreated(LocalDateTime.ofInstant(att.getCreation().toInstant(),
						DANSK_TID));
			}
		}

		// Author from practitioner + contact extensions
		Extension practitionerExt = payload.getExtensionByUrl(EXT_PRACTITIONER);
		if (practitionerExt != null && practitionerExt.getValue() instanceof org.hl7.fhir.r4.model.Reference authorRef) {
			PractitionerRole role = resolveReference(bundle, authorRef, PractitionerRole.class);
			if (role.hasCode()) {
				CodeableConcept roleCode = role.getCodeFirstRep();
				if (roleCode.hasCoding() && roleCode.getCodingFirstRep().hasCode()) {
					PractitionerRoleCode roleEnum = PractitionerRoleCode.fromCode(roleCode.getCodingFirstRep().getCode());
					mp.setAuthorRole(roleEnum);
				}
				if (mp.getAuthorRole() == null && roleCode.hasText()) {
					mp.setAuthorRoleText(roleCode.getText());
				}
			}
			if (role.hasPractitioner()) {
				Practitioner practitioner = resolveReference(bundle, role.getPractitioner(), Practitioner.class);
				mp.setAuthorName(formatPractitionerName(practitioner));
			}
		}

		Extension contactExt = payload.getExtensionByUrl(EXT_CONTACT);
		if (contactExt != null && contactExt.getValue() instanceof ContactPoint contactPoint) {
			mp.setAuthorPhone(contactPoint.getValue());
		}

		mp.setAuthorOrganisation(organisationOf(bundle, mp.getIdentifier()));
		return mp;
	}

	/**
	 * Afsnittets afsenderorganisation: den Provenance der navngiver afsnittet i sin entity, peger
	 * i sin agent på den organisation der skrev det. I en tråd er det ikke nødvendigvis den
	 * organisation der sendte beskeden.
	 */
	private String organisationOf(Bundle bundle, String payloadIdentifier) {
		if (payloadIdentifier == null) {
			return null;
		}
		return findResources(bundle, Provenance.class).stream()
				.filter(p -> p.getEntity().stream().anyMatch(e -> e.hasWhat()
						&& e.getWhat().hasIdentifier()
						&& payloadIdentifier.equals(e.getWhat().getIdentifier().getValue())))
				.flatMap(p -> p.getAgent().stream())
				.filter(Provenance.ProvenanceAgentComponent::hasWho)
				.map(agent -> findReferenced(bundle, agent.getWho(), Organization.class).orElse(null))
				.filter(Objects::nonNull)
				.map(org -> org.hasName() ? org.getName()
						: sorUnitNames.apply(identifier(org, SYSTEM_SOR))
								.or(() -> Optional.ofNullable(identifier(org, SYSTEM_GLN)).map(gln -> "Lokationsnr. " + gln))
								.orElse(null))
				.filter(Objects::nonNull)
				.findFirst().orElse(null);
	}

	private static String identifier(Organization org, String system) {
		return org.getIdentifier().stream()
				.filter(id -> system.equals(id.getSystem()) && id.hasValue())
				.map(Identifier::getValue)
				.findFirst().orElse(null);
	}

	private void applyAuthorInfoFromPayload(Mail mail, Communication.CommunicationPayloadComponent payload, Bundle bundle) {
		Extension practitionerExt = payload.getExtensionByUrl(EXT_PRACTITIONER);
		if (practitionerExt != null && practitionerExt.getValue() instanceof org.hl7.fhir.r4.model.Reference authorRef) {
			PractitionerRole role = resolveReference(bundle, authorRef, PractitionerRole.class);
			if (role.hasCode()) {
				CodeableConcept roleCode = role.getCodeFirstRep();
				if (roleCode.hasCoding() && roleCode.getCodingFirstRep().hasCode()) {
					PractitionerRoleCode roleEnum = PractitionerRoleCode.fromCode(roleCode.getCodingFirstRep().getCode());
					mail.setAuthorRole(roleEnum);
				}
				if (mail.getAuthorRole() == null && roleCode.hasText()) {
					mail.setAuthorRoleText(roleCode.getText());
				}
			}
			if (role.hasPractitioner()) {
				Practitioner practitioner = resolveReference(bundle, role.getPractitioner(), Practitioner.class);
				mail.setAuthorName(formatPractitionerName(practitioner));
			}
		}

		Extension contactExt = payload.getExtensionByUrl(EXT_CONTACT);
		if (contactExt != null && contactExt.getValue() instanceof ContactPoint contactPoint) {
			mail.setAuthorPhone(contactPoint.getValue());
		}
	}

	/** Specifik afsender eller modtager: et CareTeam eller en PractitionerRole, som brugeren skal kunne læse den. */
	private String describeParty(Bundle bundle, org.hl7.fhir.r4.model.Reference reference) {
		Optional<CareTeam> team = findReferenced(bundle, reference, CareTeam.class);
		if (team.isPresent()) {
			return team.get().getName();
		}
		return findReferenced(bundle, reference, PractitionerRole.class)
				.map(role -> describeRole(bundle, role))
				.orElse(null);
	}

	private String describeRole(Bundle bundle, PractitionerRole role) {
		List<String> parts = new ArrayList<>();
		findReferenced(bundle, role.getPractitioner(), Practitioner.class)
				.map(this::formatPractitionerName)
				.filter(name -> !name.isBlank())
				.ifPresent(parts::add);
		if (role.hasCode()) {
			CodeableConcept code = role.getCodeFirstRep();
			PractitionerRoleCode known = PractitionerRoleCode.fromCode(code.getCodingFirstRep().getCode());
			String title = known != null ? known.getDisplayName() : code.getText();
			if (title != null) {
				parts.add(title);
			}
		}
		if (parts.isEmpty()) {
			findReferenced(bundle, role.getOrganization(), Organization.class)
					.map(Organization::getName)
					.ifPresent(parts::add);
		}
		return parts.isEmpty() ? null : String.join(", ", parts);
	}

	private String formatPractitionerName(Practitioner practitioner) {
		return practitioner.hasName() ? Objects.toString(name(practitioner.getNameFirstRep()), "") : null;
	}

	// ── Resource builders ───────────────────────────────────────────────────

	private MessageHeader buildMessageHeader(String id, String communicationId, String senderOrgId, String receiverOrgId, String senderSorId, String receiverSorId) {
		MessageHeader header = new MessageHeader();
		header.setId(id);
		header.getMeta().addProfile(PROFILE_MESSAGE_HEADER);
		header.setEvent(new Coding(SYSTEM_EVENT, EVENT_CODE, "Care Communication Message"));

		MessageHeader.MessageDestinationComponent destination = header.addDestination();
		destination.addExtension(new Extension(EXT_DESTINATION_USE, new Coding(SYSTEM_DESTINATION_USE, "primary", null)));
		destination.setEndpoint(SOR_ENDPOINT + receiverSorId);
		destination.setReceiver(ref(ResourceType.Organization, receiverOrgId));

		header.setSender(ref(ResourceType.Organization, senderOrgId));
		header.getSource().setEndpoint(SOR_ENDPOINT + senderSorId);
		header.addFocus(ref(ResourceType.Communication, communicationId));
		header.setDefinition(MESSAGE_DEFINITION);
		return header;
	}

	/**
	 * Sets category and topic, and the priority that follows from them.
	 * <p>
	 * A new message states both itself. A reply or forward inherits the thread's — unless the sender
	 * changed them, which is exactly what use cases S2.A2 and S3.A2 are about. Both were copied from
	 * the thread unconditionally, so a category or topic the user edited in the draft was dropped on
	 * send, silently. The fallback matters just as much: the reply draft the UI builds carries no
	 * category at all, so without it every reply would lose the thread's.
	 * <p>
	 * Priority is read off the category the message ends up with, not the one it inherited, or moving
	 * a thread to {@code regarding-referral} could not carry a priority with it.
	 *
	 * @param previousComm the message being answered or forwarded, or {@code null} for a new message.
	 */
	private void applyCategoryTopicAndPriority(Communication comm, Mail mail, Communication previousComm) {
		if (mail.getCategory() != null) {
			comm.addCategory(categoryConcept(mail.getCategory().getCode()));
		}
		else if (previousComm != null && previousComm.hasCategory()) {
			comm.addCategory(previousComm.getCategoryFirstRep().copy());
		}
		else {
			comm.addCategory(categoryConcept(CareCommunicationCategory.OTHER.getCode()));
		}

		if (mail.getSubject() != null && !mail.getSubject().isBlank()) {
			comm.setTopic(new CodeableConcept().setText(mail.getSubject()));
		}
		else if (previousComm != null && previousComm.hasTopic()) {
			comm.setTopic(previousComm.getTopic().copy());
		}

		boolean regardingReferral = CareCommunicationCategory.REGARDING_REFERRAL.getCode()
				.equals(comm.getCategoryFirstRep().getCodingFirstRep().getCode());
		if (regardingReferral && mail.isHighPriority()) {
			comm.setPriority(Communication.CommunicationPriority.ASAP);
		}
	}

	/** Forløbet hører til tråden, ikke til den enkelte besked, så det følger både svar og videresendelse. */
	private static void carryOverEncounter(Communication comm, Communication previousComm) {
		if (previousComm.hasEncounter()) {
			comm.setEncounter(previousComm.getEncounter().copy());
		}
	}

	private static CodeableConcept categoryConcept(String code) {
		return new CodeableConcept().addCoding(new Coding(SYSTEM_CATEGORY, code, null));
	}

	private Communication buildCommunication(String id, String communicationIdentifier, String patientId, String practitionerRoleId, String senderOrgId, String payloadIdentifier, Mail mail, Date timestamp) {
		Communication comm = new Communication();
		comm.setId(id);
		comm.getMeta().addProfile(PROFILE_COMMUNICATION);
		comm.addIdentifier(new Identifier().setValue(communicationIdentifier));
		comm.setStatus(Communication.CommunicationStatus.UNKNOWN);

		comm.setSubject(ref(ResourceType.Patient, patientId));
		applyCategoryTopicAndPriority(comm, mail, null);

		Communication.CommunicationPayloadComponent textPayload = comm.addPayload();
		textPayload.setContent(new StringType(htmlToPlainText(mail.getContent())));
		textPayload.addExtension(new Extension(EXT_DATETIME, new DateTimeType(timestamp)));
		textPayload.addExtension(buildPayloadIdentifierExtension(payloadIdentifier, senderOrgId));
		textPayload.addExtension(new Extension(EXT_PRACTITIONER, ref(ResourceType.PractitionerRole, practitionerRoleId)));

		String phone = mail.getAuthorPhone() != null ? mail.getAuthorPhone() : "00000000";
		ContactPoint phoneContact = new ContactPoint()
				.setSystem(ContactPoint.ContactPointSystem.PHONE)
				.setValue(phone);
		textPayload.addExtension(new Extension(EXT_CONTACT, phoneContact));

		return comm;
	}

	private Communication buildReplyCommunication(String id, String communicationIdentifier,
			String patientId, String practitionerRoleId, String senderOrgId,
			String payloadIdentifier, Mail mail, Date timestamp, Communication previousComm,
			Optional<org.hl7.fhir.r4.model.Reference> specificRecipient,
			Optional<org.hl7.fhir.r4.model.Reference> specificSender) {

		Communication comm = new Communication();
		comm.setId(id);
		comm.getMeta().addProfile(PROFILE_COMMUNICATION);
		comm.addIdentifier(new Identifier().setValue(communicationIdentifier));
		comm.setStatus(Communication.CommunicationStatus.UNKNOWN);

		comm.setSubject(ref(ResourceType.Patient, patientId));
		carryOverEncounter(comm, previousComm);
		specificSender.ifPresent(reference -> comm.addExtension(new Extension(EXT_SENDER, reference)));
		specificRecipient.ifPresent(comm::addRecipient);
		applyCategoryTopicAndPriority(comm, mail, previousComm);

		// Copy historical payloads, stripping attachment.data (metadata only)
		for (Communication.CommunicationPayloadComponent prev : previousComm.getPayload()) {
			Communication.CommunicationPayloadComponent copy = prev.copy();
			if (copy.hasContentAttachment()) {
				copy.getContentAttachment().setData(null);
			}
			comm.addPayload(copy);
		}

		// Append the new payload from the reply author
		Communication.CommunicationPayloadComponent newPayload = comm.addPayload();
		newPayload.setContent(new StringType(htmlToPlainText(mail.getContent())));
		newPayload.addExtension(new Extension(EXT_DATETIME, new DateTimeType(timestamp)));
		newPayload.addExtension(buildPayloadIdentifierExtension(payloadIdentifier, senderOrgId));
		newPayload.addExtension(new Extension(EXT_PRACTITIONER,
				ref(ResourceType.PractitionerRole, practitionerRoleId)));
		String phone = mail.getAuthorPhone() != null ? mail.getAuthorPhone() : "00000000";
		newPayload.addExtension(new Extension(EXT_CONTACT,
				new ContactPoint().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue(phone)));

		return comm;
	}

	private Provenance buildReplyProvenance(String id, String messageHeaderId, String senderOrgId,
			List<String> payloadIdentifiers, Date timestamp, String previousMessageHeaderId) {
		Provenance provenance = new Provenance();
		provenance.setId(id);
		provenance.getMeta().addProfile(PROFILE_CC_PROVENANCE);
		provenance.addTarget(messageHeaderRef(messageHeaderId));
		provenance.setOccurred(new DateTimeType(timestamp));
		provenance.setRecorded(timestamp);
		provenance.setActivity(new CodeableConcept().addCoding(
				new Coding(SYSTEM_ACTIVITY, "reply-message", "A message has been replied to")));

		Provenance.ProvenanceAgentComponent agent = provenance.addAgent();
		agent.setWho(ref(ResourceType.Organization, senderOrgId));

		addSourceEntities(provenance, payloadIdentifiers);

		// Revision entity: the previous MessageHeader (the one being replied to)
		Provenance.ProvenanceEntityComponent revisionEntity = provenance.addEntity();
		revisionEntity.setRole(Provenance.ProvenanceEntityRole.REVISION);
		revisionEntity.setWhat(messageHeaderRef(previousMessageHeaderId));

		return provenance;
	}

	private Communication buildForwardCommunication(String id, String communicationIdentifier,
			String patientId, Mail mail, Date timestamp, Communication previousComm,
			Map<String, byte[]> historicalAttachmentDataByPayload,
			String newPractitionerRoleId, String senderOrgId, String newPayloadIdentifier) {

		Communication comm = new Communication();
		comm.setId(id);
		comm.getMeta().addProfile(PROFILE_COMMUNICATION);
		comm.addIdentifier(new Identifier().setValue(communicationIdentifier));
		comm.setStatus(Communication.CommunicationStatus.UNKNOWN);

		comm.setSubject(ref(ResourceType.Patient, patientId));
		carryOverEncounter(comm, previousComm);
		applyCategoryTopicAndPriority(comm, mail, previousComm);

		// Copy historical payloads. Re-populate attachment data for forward.
		// The identifier extension keeps its original assigner: the profile requires it, and
		// MedCom's own forward example (S-E-forward-77c771ca) carries the assigning organization
		// along with the thread. See carryOverReferencedOrganizations below.
		for (Communication.CommunicationPayloadComponent prev : previousComm.getPayload()) {
			Communication.CommunicationPayloadComponent copy = prev.copy();

			if (copy.hasContentAttachment()) {
				Attachment att = copy.getContentAttachment();
				// Nøglen er afsnittets identifikator: to bilag i samme tråd kan godt hedde det samme.
				Extension idExt = copy.getExtensionByUrl(EXT_IDENTIFIER);
				byte[] data = historicalAttachmentDataByPayload != null && idExt != null && idExt.getValue() instanceof Identifier payloadId
						? historicalAttachmentDataByPayload.get(payloadId.getValue())
						: null;
				if (data != null) {
					att.setData(data);
				} else {
					log.warn("No local data found for forwarded attachment '{}' — sending metadata only", att.getTitle());
				}
			}
			comm.addPayload(copy);
		}

		// Optional: the forwarder's own note as a new payload
		if (newPayloadIdentifier != null) {
			Communication.CommunicationPayloadComponent newPayload = comm.addPayload();
			newPayload.setContent(new StringType(htmlToPlainText(mail.getContent())));
			newPayload.addExtension(new Extension(EXT_DATETIME, new DateTimeType(timestamp)));
			newPayload.addExtension(buildPayloadIdentifierExtension(newPayloadIdentifier, senderOrgId));
			newPayload.addExtension(new Extension(EXT_PRACTITIONER,
					ref(ResourceType.PractitionerRole, newPractitionerRoleId)));
			String phone = mail.getAuthorPhone() != null ? mail.getAuthorPhone() : "00000000";
			newPayload.addExtension(new Extension(EXT_CONTACT,
					new ContactPoint().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue(phone)));
		}

		return comm;
	}

	private Provenance buildForwardProvenance(String id, String messageHeaderId, String senderOrgId,
			List<String> payloadIdentifiers, Date timestamp, String previousMessageHeaderId) {
		Provenance provenance = new Provenance();
		provenance.setId(id);
		provenance.getMeta().addProfile(PROFILE_CC_PROVENANCE);
		provenance.addTarget(messageHeaderRef(messageHeaderId));
		provenance.setOccurred(new DateTimeType(timestamp));
		provenance.setRecorded(timestamp);
		provenance.setActivity(new CodeableConcept().addCoding(
				new Coding(SYSTEM_ACTIVITY, "forward-message", "A message has been forwarded and potentially changed")));

		Provenance.ProvenanceAgentComponent agent = provenance.addAgent();
		agent.setWho(ref(ResourceType.Organization, senderOrgId));

		addSourceEntities(provenance, payloadIdentifiers);

		// Revision entity: the MessageHeader this message forwards. It is what ties the forward to
		// what it came from, and MedCom's test bed reads the link straight off it.
		Provenance.ProvenanceEntityComponent revisionEntity = provenance.addEntity();
		revisionEntity.setRole(Provenance.ProvenanceEntityRole.REVISION);
		revisionEntity.setWhat(messageHeaderRef(previousMessageHeaderId));

		return provenance;
	}

	/**
	 * Adds a payload for each file the sender attached to this message.
	 * <p>
	 * The same for a new message, a reply and a forward — a reply carrying a file is use case S2.A1,
	 * and it used to produce a message with the file silently missing.
	 */
	private List<String> addAttachmentPayloads(Communication communication, Mail mail,
			Map<String, byte[]> attachmentData, String senderOrgId, Date timestamp) {

		List<String> identifiers = new ArrayList<>();
		if (mail.getReferences() == null) {
			return identifiers;
		}
		for (Reference ref : mail.getReferences()) {
			Attachment attachment = attachmentFor(ref, attachmentData);
			if (attachment == null) {
				continue;
			}
			String attachId = "urn:uuid:" + UUID.randomUUID();
			communication.addPayload(buildAttachmentPayload(attachment, attachId, senderOrgId, timestamp));
			identifiers.add(attachId);
		}
		return identifiers;
	}

	/**
	 * The attachment a reference stands for, or {@code null} if it carries no document.
	 * <p>
	 * A MedCom message can attach a document in two ways: the file itself, or a link to where it
	 * lives. Only the first was carried into FHIR, so a linked document was dropped on conversion —
	 * silently, since a reference that is skipped leaves nothing behind to notice. A {@code SUP}
	 * reference points at another message rather than a document and has no attachment to make.
	 */
	private Attachment attachmentFor(Reference ref, Map<String, byte[]> attachmentData) {
		return switch (ref.getReferenceType()) {
			case BIN -> binaryAttachment(ref, attachmentData);
			case URL -> linkedAttachment(ref);
			case SUP -> null;
		};
	}

	/** Uden creation: vi kender ikke filens egen oprettelsestid, og afsendelsestidspunktet er ikke den (Send 3.3.2.10). */
	private Attachment binaryAttachment(Reference ref, Map<String, byte[]> attachmentData) {
		Attachment attachment = new Attachment();
		attachment.setTitle(filenameStem(ref.getFilename()));
		attachment.setContentType(mimeTypeFromFilename(ref.getFilename()));
		byte[] data = attachmentData != null ? attachmentData.get(ref.getObjectIdentifier()) : null;
		if (data != null) {
			attachment.setData(data);
		}
		return attachment;
	}

	/**
	 * A document offered by link rather than carried along.
	 * <p>
	 * Only {@code url} and {@code title} are set. The profile requires a title and makes the rest
	 * mustSupport but optional, and the two we leave out we do not know: a URL does not tell us what
	 * it serves, and the document at the other end was not created by this message. Guessing a
	 * content type from the address would state something we cannot see.
	 * <p>
	 * The title falls back to the address itself, which is at least true, when the sender supplied no
	 * description — the element is required and must say something.
	 */
	private Attachment linkedAttachment(Reference ref) {
		Attachment attachment = new Attachment();
		attachment.setUrl(ref.getReferenceUrl());
		attachment.setTitle(ref.getReferenceDescription() != null && !ref.getReferenceDescription().isBlank()
				? ref.getReferenceDescription()
				: ref.getReferenceUrl());
		return attachment;
	}

	/** Ingen forfatter-extension: forfatteroplysninger på bilag understøtter vi ikke (Send 3.3.2.10). */
	private Communication.CommunicationPayloadComponent buildAttachmentPayload(Attachment attachment,
			String attachIdentifier, String senderOrgId, Date timestamp) {

		Communication.CommunicationPayloadComponent payload = new Communication.CommunicationPayloadComponent();
		payload.setContent(attachment);
		payload.addExtension(new Extension(EXT_DATETIME, new DateTimeType(timestamp)));
		payload.addExtension(buildPayloadIdentifierExtension(attachIdentifier, senderOrgId));
		return payload;
	}

	private org.hl7.fhir.r4.model.Patient buildPatient(String id, Patient patient) {
		org.hl7.fhir.r4.model.Patient fhirPatient = new org.hl7.fhir.r4.model.Patient();
		fhirPatient.setId(id);
		fhirPatient.getMeta().addProfile(PROFILE_PATIENT);
		String system = patient.isAlternativeIdentifier() ? SYSTEM_ECPR : SYSTEM_CPR;
		fhirPatient.addIdentifier(new Identifier().setSystem(system).setValue(patient.getCpr()));
		if (patient.getName() != null) {
			HumanName name = new HumanName().setUse(HumanName.NameUse.OFFICIAL);
			String[] parts = patient.getName().split(" ");
			String familyName = parts[parts.length - 1];
			name.setFamily(familyName);
			if (parts.length > 1) {
				for (int i = 0; i < parts.length - 1; i++) {
					name.addGiven(parts[i]);
				}
			}
			fhirPatient.addName(name);
		}
		return fhirPatient;
	}

	private Practitioner buildPractitioner(String id, Mail mail) {
		Practitioner practitioner = new Practitioner();
		practitioner.setId(id);
		practitioner.getMeta().addProfile(PROFILE_PRACTITIONER);
		HumanName name = new HumanName();

		if (mail.getAuthorName() != null) {
			String[] parts = mail.getAuthorName().trim().split("\\s+");
			// Ét ord kan ikke afgøres som efternavn, så det står som fornavn (Send 3.3.2.6).
			if (parts.length > 1) {
				name.setFamily(parts[parts.length - 1]);
			}
			for (int i = 0; i < Math.max(parts.length - 1, 1); i++) {
				name.addGiven(parts[i]);
			}
		} else {
			name.setFamily("Ukendt");
			name.addGiven("Forfatter");
		}

		practitioner.addName(name);
		return practitioner;
	}

	private PractitionerRole buildPractitionerRole(String id, String practitionerId, String senderOrgId, Mail mail) {
		PractitionerRole role = new PractitionerRole();
		role.setId(id);
		role.getMeta().addProfile(PROFILE_PRACTITIONER_ROLE);
		role.setPractitioner(ref(ResourceType.Practitioner, practitionerId));
		role.setOrganization(ref(ResourceType.Organization, senderOrgId));
		if (mail.getAuthorRole() != null) {
			String system = mail.getAuthorRole().isAutorisationsregistret()
					? SYSTEM_PRACTITIONER_ROLE_AUT
					: SYSTEM_PRACTITIONER_ROLE;
			role.addCode(new CodeableConcept().addCoding(
					new Coding(system, mail.getAuthorRole().getCode(), null)));
		} else {
			role.addCode(new CodeableConcept().setText(mail.getAuthorRoleText()));
		}
		return role;
	}

	/**
	 * Profilen: "If more payloads are added, each payload must be represented with an individual
	 * entity." Ét trin kan tilføje både en tekst og flere bilag.
	 */
	private static List<String> concat(String first, List<String> rest) {
		List<String> alle = new ArrayList<>();
		if (first != null) {
			alle.add(first);
		}
		alle.addAll(rest);
		return alle;
	}

	private static void addSourceEntities(Provenance provenance, List<String> payloadIdentifiers) {
		payloadIdentifiers.stream().filter(Objects::nonNull).forEach(identifier -> {
			Provenance.ProvenanceEntityComponent entity = provenance.addEntity();
			entity.setRole(Provenance.ProvenanceEntityRole.SOURCE);
			entity.setWhat(new org.hl7.fhir.r4.model.Reference()
					.setIdentifier(new Identifier().setValue(identifier)));
		});
	}

	private Provenance buildProvenance(String id, String messageHeaderId, String senderOrgId, List<String> payloadIdentifiers, Date timestamp) {
		Provenance provenance = new Provenance();
		provenance.setId(id);
		provenance.getMeta().addProfile(PROFILE_CC_PROVENANCE);
		provenance.addTarget(messageHeaderRef(messageHeaderId));
		provenance.setOccurred(new DateTimeType(timestamp));
		provenance.setRecorded(timestamp);
		provenance.setActivity(new CodeableConcept().addCoding(new Coding(SYSTEM_ACTIVITY, "new-message", "A new message has been sent")));
		Provenance.ProvenanceAgentComponent agent = provenance.addAgent();
		agent.setWho(ref(ResourceType.Organization, senderOrgId));
		addSourceEntities(provenance, payloadIdentifiers);
		return provenance;
	}

	// ── Parsing helpers (incoming) ──────────────────────────────────────────

	/**
	 * Hvad beskeden er, læst af den nyeste Provenance. Et svar bærer både {@code reply-message}
	 * for sit eget afsnit og {@code new-message} for det afsnit det svarer på, så det er
	 * tidspunktet og ikke rækkefølgen der afgør hvilken der gælder beskeden.
	 */
	private MessageKind messageKind(Bundle bundle) {
		return findResources(bundle, Provenance.class).stream()
				.filter(Provenance::hasRecorded)
				.max(Comparator.comparing(Provenance::getRecorded))
				.map(provenance -> provenance.getActivity().getCodingFirstRep().getCode())
				.map(code -> switch (code == null ? "" : code) {
					case "reply-message" -> MessageKind.REPLY;
					case "forward-message" -> MessageKind.FORWARD;
					default -> MessageKind.NEW;
				})
				.orElse(MessageKind.NEW);
	}

	private static String identifierTypeName(String system) {
		return switch (system == null ? "" : system) {
			case SYSTEM_CPR -> "CPR";
			// Samme navn som hovednummeret, som kun ved at det er et erstatningsnummer (Send 3.4.1.5).
			case SYSTEM_ECPR, SYSTEM_DECPR -> "e-CPR";
			default -> "Andet nummer";
		};
	}

	private Patient parsePatient(org.hl7.fhir.r4.model.Patient fhirPatient) {
		Patient patient = new Patient();
		if (fhirPatient.hasIdentifier()) {
			// En patient må bære både CPR og erstatningsnummer, og MedComs eksempler lægger
			// erstatningsnummeret først — så rækkefølgen i beskeden kan ikke bruges til at vælge.
			Identifier id = fhirPatient.getIdentifier().stream()
					.filter(i -> SYSTEM_CPR.equals(i.getSystem()))
					.findFirst()
					.orElseGet(fhirPatient::getIdentifierFirstRep);
			patient.setCpr(id.getValue());
			patient.setAlternativeIdentifier(!SYSTEM_CPR.equals(id.getSystem()));
			String øvrige = fhirPatient.getIdentifier().stream()
					.filter(other -> other != id)
					.map(other -> identifierTypeName(other.getSystem()) + " " + other.getValue())
					.collect(java.util.stream.Collectors.joining(", "));
			patient.setOtherIdentifiers(øvrige.isBlank() ? null : øvrige);
		}
		if (fhirPatient.hasName()) {
			patient.setName(Objects.toString(name(fhirPatient.getNameFirstRep()), ""));
		}
		return patient;
	}

	Recipient parseOrganization(Organization org) {
		Recipient recipient = new Recipient();
		for (Identifier id : org.getIdentifier()) {
			if (SYSTEM_GLN.equals(id.getSystem())) {
				recipient.setEanIdentifier(id.getValue());
			} else if (SYSTEM_SOR.equals(id.getSystem())) {
				recipient.setIdentifier(id.getValue());
				recipient.setSorCode(id.getValue());
			}
		}
		recipient.setIdentifierCode(IdentifierCode.sorkode);
		// Navnet er valgfrit i messaging-profilen, og MedComs egne eksempler udelader det. Så slås
		// SOR-id'et op, og ellers er lokationsnummeret det eneste sande vi kan skrive i stedet.
		String name = org.hasName() ? org.getName()
				: sorUnitNames.apply(recipient.getSorCode()).orElseGet(() -> nullSafeName(recipient));
		recipient.setFullOrganisationName(name);
		recipient.setShortOrganisationName(name.length() > 35 ? name.substring(0, 35) : name);
		return recipient;
	}

	private static String nullSafeName(Recipient recipient) {
		if (recipient.getEanIdentifier() != null) {
			return "Lokationsnr. " + recipient.getEanIdentifier();
		}
		return recipient.getIdentifier() != null ? recipient.getIdentifier() : "Ukendt organisation";
	}

	// ── Utility methods ─────────────────────────────────────────────────────

	static String htmlToPlainText(String html) {
		if (html == null || html.isEmpty()) {
			return "";
		}
		String text = html;
		text = text.replaceAll("(?i)<br\\s*/?>", "\n");
		text = text.replaceAll("(?i)</p>", "\n");
		text = text.replaceAll("(?i)</div>", "\n");
		text = text.replaceAll("(?i)</li>", "\n");
		text = text.replaceAll("<[^>]+>", "");
		text = text.replace("&amp;", "&");
		text = text.replace("&lt;", "<");
		text = text.replace("&gt;", ">");
		text = text.replace("&quot;", "\"");
		text = text.replace("&#39;", "'");
		text = text.replace("&nbsp;", " ");
		text = text.replace("&#160;", " ");
		text = text.replaceAll("\n{3,}", "\n\n");
		return text.trim();
	}

	static String plainTextToHtml(String plainText) {
		if (plainText == null || plainText.isEmpty()) {
			return "";
		}
		return plainText.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br/>");
	}

	/** medcom-core-attachmentMimeTypes: MedCom tillader kun disse seks typer som bilag. */
	private static final Set<String> ALLOWED_ATTACHMENT_MIME_TYPES = Set.of(
			"application/pdf", "image/gif", "image/jpeg", "image/png", "image/tiff", "image/bmp");

	public static boolean isAttachmentTypeAllowed(String filename) {
		return ALLOWED_ATTACHMENT_MIME_TYPES.contains(mimeTypeFromFilename(filename));
	}

	static String mimeTypeFromFilename(String filename) {
		if (filename == null) {
			return "application/octet-stream";
		}
		String lower = filename.toLowerCase();
		if (lower.endsWith(".pdf")) return "application/pdf";
		if (lower.endsWith(".png")) return "image/png";
		if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
		if (lower.endsWith(".gif")) return "image/gif";
		if (lower.endsWith(".bmp")) return "image/bmp";
		if (lower.endsWith(".tif") || lower.endsWith(".tiff")) return "image/tiff";
		if (lower.endsWith(".txt")) return "text/plain";
		if (lower.endsWith(".rtf")) return "text/rtf";
		if (lower.endsWith(".doc")) return "application/msword";
		if (lower.endsWith(".xls")) return "application/vnd.ms-excel";
		if (lower.endsWith(".xml")) return "application/xml";
		if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
		if (lower.endsWith(".zip")) return "application/zip";
		if (lower.endsWith(".avi")) return "video/x-msvideo";
		if (lower.endsWith(".mpg") || lower.endsWith(".mpeg")) return "video/mpeg";
		if (lower.endsWith(".wav")) return "audio/wav";
		if (lower.endsWith(".dcm")) return "application/dicom";
		return "application/octet-stream";
	}

	static String extensionFromMimeType(String mimeType) {
		if (mimeType == null) {
			return null;
		}
		return switch (mimeType.toLowerCase()) {
			case "application/pdf" -> "pdf";
			case "image/png" -> "png";
			case "image/jpeg" -> "jpeg";
			case "image/gif" -> "gif";
			case "image/bmp" -> "bmp";
			case "image/tiff" -> "tiff";
			case "text/plain" -> "txt";
			case "text/rtf" -> "rtf";
			case "application/msword" -> "doc";
			case "application/vnd.ms-excel" -> "xls";
			case "application/zip" -> "zip";
			default -> null;
		};
	}

	public static String filenameStem(String filename) {
		if (filename == null) {
			return "attachment";
		}
		int lastDot = filename.lastIndexOf('.');
		if (lastDot > 0) {
			return filename.substring(0, lastDot);
		}
		return filename;
	}

	private Extension buildPayloadIdentifierExtension(String identifierValue, String assignerOrgId) {
		Identifier identifier = new Identifier();
		identifier.setValue(identifierValue);
		identifier.setAssigner(ref(ResourceType.Organization, assignerOrgId));
		return new Extension(EXT_IDENTIFIER, identifier);
	}

}
