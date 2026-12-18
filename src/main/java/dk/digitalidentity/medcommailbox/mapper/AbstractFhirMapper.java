package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.FhirContext;
import org.hl7.fhir.r4.model.Address;
import org.hl7.fhir.r4.model.Attachment;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.ContactPoint;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.DomainResource;
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.HumanName;
import org.hl7.fhir.r4.model.IdType;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Narrative;
import org.hl7.fhir.r4.model.Organization;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Provenance;
import org.hl7.fhir.r4.model.PractitionerRole;
import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.OperationOutcome;
import org.hl7.fhir.r4.model.MessageHeader;
import org.hl7.fhir.r4.model.Communication;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.ResourceType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Shared FHIR mapping utilities used by both CareCommunication and Acknowledgement mappers.
 */
public abstract class AbstractFhirMapper {

	protected static final String SYSTEM_GLN = "https://www.gs1.org/gln";
	protected static final String SYSTEM_SOR = "urn:oid:1.2.208.176.1.1";
	protected static final String SYSTEM_EVENT = "http://medcomfhir.dk/ig/terminology/CodeSystem/medcom-messaging-eventCodes";
	protected static final String SYSTEM_ACTIVITY = "http://medcomfhir.dk/ig/terminology/CodeSystem/medcom-messaging-activityCodes";
	protected static final String SYSTEM_DESTINATION_USE = "http://medcomfhir.dk/ig/terminology/CodeSystem/medcom-messaging-destinationUse";
	protected static final String PROFILE_ORGANIZATION = "http://medcomfhir.dk/ig/messaging/StructureDefinition/medcom-messaging-organization";
	protected static final String PROFILE_PROVENANCE = "http://medcomfhir.dk/ig/messaging/StructureDefinition/medcom-messaging-provenance";
	protected static final String EXT_DESTINATION_USE = "http://medcomfhir.dk/ig/messaging/StructureDefinition/medcom-messaging-destinationUseExtension";
	private static final String EXT_SENDER = "http://medcomfhir.dk/ig/core/StructureDefinition/medcom-core-sender-extension";

	/**
	 * The base every entry's {@code fullUrl} is built on.
	 * <p>
	 * It is an identifier, not an address. We expose no FHIR REST endpoint and nothing dereferences
	 * this URL; a fullUrl only has to identify the entry uniquely, which the UUID in it already does.
	 * Same use as {@code locationNumberConstraintName} in the configuration — an os2korrespondance.dk
	 * URI that names something of ours without pointing at a live resource.
	 */
	protected static final String FHIR_BASE = "http://os2korrespondance.dk/fhir";

	protected final FhirContext fhirContext;

	protected AbstractFhirMapper(FhirContext fhirContext) {
		this.fhirContext = fhirContext;
	}

	// ── Bundle operations ───────────────────────────────────────────────────

	/**
	 * A reference to another entry in the same bundle, in the relative form {@code <Type>/<id>}.
	 * <p>
	 * This is the form every MedCom example uses, and MedCom's test bed asserts on it directly —
	 * stripping the {@code MessageHeader/} prefix from {@code Provenance.target} and comparing what
	 * remains to the header's id. A {@code urn:uuid:} reference fails that comparison.
	 * <p>
	 * Relative references and absolute fullUrls belong together: a relative reference resolves only
	 * when the <em>referring</em> entry's fullUrl is absolute, which is why {@link #addEntry} builds
	 * fullUrls on {@link #FHIR_BASE}. Emitting one without the other makes the validator reject the
	 * bundle — "there is a resource in the bundle with the same type and id, but it does not match
	 * because of the fullUrl based rules around matching relative references".
	 */
	protected static Reference ref(ResourceType type, String id) {
		return new Reference(type.name() + "/" + logicalId(id));
	}

	/**
	 * Rewrites every reference that points at an entry in this bundle into the relative
	 * {@code <Type>/<id>} form, and leaves the rest alone.
	 * <p>
	 * Replies and forwards carry resources over from the message they answer, and those arrive
	 * addressed the way its sender addressed them — an absolute REST URL, whose references are
	 * already relative, or {@code urn:uuid:}, whose are not and would dangle here. Which one we get
	 * is the sender's choice, not ours. Call this once the bundle holds every entry it is going
	 * to hold.
	 * <p>
	 * A reference matching no entry is left untouched: it points somewhere outside the bundle, like
	 * the MessageHeader an acknowledgement answers.
	 */
	protected void normalizeInternalReferences(Bundle bundle) {
		Map<String, String> typeByLogicalId = new HashMap<>();
		for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
			if (entry.getResource() != null) {
				typeByLogicalId.put(logicalId(entry.getResource()), entry.getResource().fhirType());
			}
		}
		for (Reference reference : referencesIn(bundle)) {
			String value = reference.getReference();
			String id = logicalId(value);
			String type = id != null ? typeByLogicalId.get(id) : null;
			if (type == null || !sameTypeOrUntyped(value, type)) {
				continue;
			}
			reference.setReference(type + "/" + id);
		}
	}

	/**
	 * Whether a reference that already names a resource type names <em>this</em> one.
	 * <p>
	 * Matching on the bare id alone would re-point a reference at whatever entry happens to share it.
	 * That matters for references whose target is deliberately elsewhere — the MessageHeader an
	 * acknowledgement answers, or a carried-over Provenance's target — where an id collision would
	 * turn an outward reference into an inward one. A reference carrying no type says nothing to
	 * contradict, so it is left to match on the id.
	 */
	protected static boolean sameTypeOrUntyped(String reference, String entryType) {
		String declared = new IdType(reference).getResourceType();
		return declared == null || declared.equals(entryType);
	}

	/**
	 * Every reference the bundle's resources hold, contained-resource references aside — those are
	 * addressed within their own container and mean nothing at bundle level.
	 */
	protected List<Reference> referencesIn(Bundle bundle) {
		List<Reference> references = new ArrayList<>();
		for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
			if (entry.getResource() == null) {
				continue;
			}
			fhirContext.newTerser()
					.getAllPopulatedChildElementsOfType(entry.getResource(), Reference.class).stream()
					.filter(reference -> reference.getReference() != null)
					.filter(reference -> !reference.getReference().startsWith("#"))
					.forEach(references::add);
		}
		return references;
	}

	/** The logical ids of the resources the bundle actually contains. */
	protected static Set<String> logicalIdsIn(Bundle bundle) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(Objects::nonNull)
				.map(AbstractFhirMapper::logicalId)
				.collect(Collectors.toSet());
	}

	/**
	 * Adds a resource that belongs to another bundle — one carried over from the message being
	 * answered or forwarded.
	 * <p>
	 * It is copied first, because everything {@link #addEntry} and {@link #normalizeInternalReferences}
	 * do is in place: ids are reset and references rewritten. Adding the original instance would edit
	 * the bundle we were handed, so the caller's copy of the previous message would silently change
	 * shape underneath it.
	 */
	protected void addCarriedOverEntry(Bundle bundle, Resource resource) {
		addEntry(bundle, resource.getId(), resource.copy());
	}

	protected void addEntry(Bundle bundle, String id, Resource resource) {
		String cleanId = logicalId(id);
		// Also reset the resource's id so it matches (HAPI serializes id directly into <id>)
		resource.setId(cleanId);
		Bundle.BundleEntryComponent entry = bundle.addEntry();
		entry.setFullUrl(FHIR_BASE + "/" + resource.fhirType() + "/" + cleanId);
		entry.setResource(resource);
	}

	/**
	 * Strips any number of 'urn:uuid:' prefixes from a resource id.
	 * HAPI populates getId() with whatever was last set, and after parsing from XML it may
	 * already contain urn:uuid:, so prepending it again creates double or triple prefixes.
	 */
	protected static String stripUrnPrefix(String id) {
		if (id == null) {
			return null;
		}
		String stripped = id;
		while (stripped.startsWith("urn:uuid:")) {
			stripped = stripped.substring("urn:uuid:".length());
		}
		return stripped;
	}

	/**
	 * A reference to a MessageHeader, including one that lives outside this bundle.
	 * <p>
	 * An acknowledgement points at the header it answers, which is in the message being acknowledged
	 * rather than in the acknowledgement itself. The form is the same either way; only resolution
	 * differs, and a reference whose target is absent resolves to nothing without being an error.
	 */
	protected static Reference messageHeaderRef(String messageHeaderId) {
		return ref(ResourceType.MessageHeader, messageHeaderId);
	}

	/**
	 * The bare logical id of a resource, whatever form its id arrived in.
	 * <p>
	 * {@code getId()} returns whatever was last set, and for a resource parsed out of a Bundle
	 * that is the entry's {@code fullUrl}. Our own bundles use {@code urn:uuid:} there, but other
	 * systems use absolute REST URLs — MedCom's test bed sends
	 * {@code https://…/api/FHIR/R4/MessageHeader/jqhkIdlhGRTGApfMcYbybye88uEP2B}. Stripping only
	 * the urn prefix leaves the whole URL behind, which then ends up embedded in references and
	 * identifiers. {@code getIdElement().getIdPart()} takes the last segment of a URL and leaves
	 * a urn intact, so strip the urn prefix afterwards.
	 */
	public static String logicalId(Resource resource) {
		return stripUrnPrefix(resource.getIdElement().getIdPart());
	}

	/**
	 * The bare logical id behind an id or reference string, whatever form it arrived in — a bare id,
	 * a {@code urn:uuid:}, a relative {@code Organization/<id>} or an absolute REST URL.
	 */
	protected static String logicalId(String id) {
		return id == null ? null : stripUrnPrefix(new IdType(id).getIdPart());
	}

	// ── Resource lookup ─────────────────────────────────────────────────────

	@SuppressWarnings("unchecked")
	protected <T extends Resource> T findResource(Bundle bundle, Class<T> type) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(type::isInstance)
				.map(r -> (T) r)
				.findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Bundle does not contain a " + type.getSimpleName()));
	}

	/**
	 * The resource a Bundle-internal reference points at, or empty if the bundle does not hold it.
	 */
	public <T extends Resource> Optional<T> findReferenced(Bundle bundle, Reference reference, Class<T> type) {
		String referenceValue = reference != null ? reference.getReference() : null;
		if (referenceValue == null || referenceValue.isBlank()) {
			return Optional.empty();
		}
		return bundle.getEntry().stream()
				.filter(entry -> matchesReference(entry, referenceValue))
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(type::isInstance)
				.map(type::cast)
				.findFirst();
	}

	protected <T extends Resource> T resolveReference(Bundle bundle, Reference ref, Class<T> type) {
		return findReferenced(bundle, ref, type)
				.orElseThrow(() -> new IllegalArgumentException(
						"Cannot resolve reference: " + (ref != null ? ref.getReference() : null)));
	}

	/**
	 * Whether a Bundle entry is what a reference points at.
	 * <p>
	 * References inside a Bundle come in more than one shape. Our own messages use
	 * {@code urn:uuid:<id>} for both the entry's fullUrl and the reference, so those match outright.
	 * Other systems put an absolute REST URL in fullUrl
	 * ({@code https://…/api/FHIR/R4/Organization/eat49uN7XAr2OpHa4rjs9qg3}) and the relative form in
	 * the reference ({@code Organization/eat49uN7XAr2OpHa4rjs9qg3}) — MedCom's test bed does exactly
	 * that. Hence the fallback to comparing logical ids.
	 * <p>
	 * The comparison is on the whole id, not a suffix: an earlier version asked whether the fullUrl
	 * ended with the referenced id, which would also match an unrelated resource whose id happens to
	 * end the same way.
	 */
	private static boolean matchesReference(Bundle.BundleEntryComponent entry, String reference) {
		if (entry.getFullUrl() != null && entry.getFullUrl().equals(reference)) {
			return true;
		}
		if (entry.getResource() == null) {
			return false;
		}
		String referencedId = stripUrnPrefix(new IdType(reference).getIdPart());
		return referencedId != null && !referencedId.isBlank()
				&& referencedId.equals(logicalId(entry.getResource()));
	}

	protected <T extends Resource> List<T> findResources(Bundle bundle, Class<T> type) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(type::isInstance)
				.map(type::cast)
				.toList();
	}

	/**
	 * Parses a FHIR Bundle in either serialisation.
	 * <p>
	 * MedCom's standard allows both, and which one arrives is the sender's choice — MedCom's own test
	 * bed hands out some test data as JSON and the rest as XML. The first non-whitespace character
	 * settles it: a JSON document opens with a brace and an XML one cannot.
	 */
	public Bundle parseBundle(String message) {
		return (Bundle) (isJson(message) ? fhirContext.newJsonParser() : fhirContext.newXmlParser())
				.parseResource(message);
	}

	/**
	 * Whether a serialised resource is JSON rather than XML.
	 * <p>
	 * A byte order mark counts as leading noise here: it is not whitespace, so {@code stripLeading}
	 * leaves it, and a BOM-prefixed JSON document would then be handed to the XML parser.
	 */
	public static boolean isJson(String message) {
		if (message == null) {
			return false;
		}
		String start = message.startsWith("\uFEFF") ? message.substring(1) : message;
		return start.stripLeading().startsWith("{");
	}

	/** Whether a serialised resource is a FHIR resource in JSON form, rather than any JSON at all. */
	public static boolean isFhirJson(String message) {
		return isJson(message) && message.contains("\"resourceType\"");
	}

	/**
	 * Finds an Organization in the previous bundle by its EAN (GLN) identifier.
	 * Used to reuse historical Organization UUIDs when building a reply/forward bundle.
	 */
	protected Optional<String> findOrganizationIdByEan(Bundle bundle, String ean) {
		if (ean == null) {
			return Optional.empty();
		}
		return findResources(bundle, Organization.class).stream()
				.filter(org -> org.getIdentifier().stream()
						.anyMatch(id -> SYSTEM_GLN.equals(id.getSystem()) && ean.equals(id.getValue())))
				.map(AbstractFhirMapper::logicalId)
				.findFirst();
	}

	// ── Resource builders ───────────────────────────────────────────────────

	protected Organization buildOrganization(String id, String eanIdentifier, String sorIdentifier, String name) {
		Organization org = new Organization();
		org.setId(id);
		org.getMeta().addProfile(PROFILE_ORGANIZATION);
		org.addIdentifier(new Identifier().setSystem(SYSTEM_GLN).setValue(eanIdentifier));
		org.addIdentifier(new Identifier().setSystem(SYSTEM_SOR).setValue(sorIdentifier));
		if (name != null) {
			org.setName(name);
		}
		return org;
	}

	// ── Narrative ───────────────────────────────────────────────────────────

	/** Dannes først når bundlen er komplet, så intet sat efter opbygningen mangler; en overført ressource beholder afsenderens. */
	protected void addNarratives(Bundle bundle) {
		for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
			if (entry.getResource() instanceof DomainResource resource && !resource.hasText()) {
				resource.setText(narrativeFor(resource));
			}
		}
	}

	/** Alle elementer IG'en markerer {@code SHALL:in-narrative}, når de findes — men aldrig et bilags indhold. */
	protected Narrative narrativeFor(Resource resource) {
		StringBuilder div = new StringBuilder("<div xmlns=\"http://www.w3.org/1999/xhtml\">");
		for (String del : describe(resource)) {
			div.append("<p>")
					.append(del.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br/>"))
					.append("</p>");
		}
		Narrative narrative = new Narrative();
		narrative.setStatus(Narrative.NarrativeStatus.GENERATED);
		narrative.setDivAsString(div.append("</div>").toString());
		return narrative;
	}

	private static List<String> describe(Resource resource) {
		List<String> dele = new ArrayList<>();
		dele.add(resource.fhirType() + " " + logicalId(resource));
		if (resource instanceof org.hl7.fhir.r4.model.Patient patient) {
			patient.getName().forEach(navn -> add(dele, "Patient", name(navn), navn.hasUse() ? navn.getUse().toCode() : null));
			patient.getIdentifier().forEach(id -> add(dele, "Identifikator", id.getValue(), id.getSystem()));
			patient.getTelecom().forEach(kontakt -> addContact(dele, kontakt));
			patient.getAddress().forEach(adresse -> add(dele, "Adresse", address(adresse)));
		}
		else if (resource instanceof Encounter encounter) {
			add(dele, "Status", encounter.hasStatus() ? encounter.getStatus().toCode() : null);
			add(dele, "Kontakttype", encounter.hasClass_() ? encounter.getClass_().getCode() : null);
			add(dele, "Patient", reference(encounter.hasSubject() ? encounter.getSubject() : null));
			encounter.getEpisodeOfCare().forEach(forloeb -> add(dele, "Forløb", reference(forloeb)));
			add(dele, "Ansvarlig organisation", reference(encounter.hasServiceProvider() ? encounter.getServiceProvider() : null));
		}
		else if (resource instanceof Organization organization) {
			add(dele, "Organisation", organization.getName());
			organization.getIdentifier().forEach(id -> add(dele, "Identifikator", id.getValue(), id.getSystem()));
		}
		else if (resource instanceof Practitioner practitioner) {
			practitioner.getName().forEach(navn -> add(dele, "Behandler", name(navn)));
		}
		else if (resource instanceof PractitionerRole role) {
			role.getCode().forEach(kode -> {
				kode.getCoding().forEach(coding -> add(dele, "Rolle", coding.getCode(), coding.getSystem()));
				add(dele, "Rolle", kode.getText());
			});
			add(dele, "Behandler", reference(role.hasPractitioner() ? role.getPractitioner() : null));
			add(dele, "Organisation", reference(role.hasOrganization() ? role.getOrganization() : null));
		}
		else if (resource instanceof Communication communication) {
			describeCommunication(communication, dele);
		}
		else if (resource instanceof MessageHeader header) {
			describeMessageHeader(header, dele);
		}
		else if (resource instanceof Provenance provenance) {
			if (provenance.hasActivity()) {
				provenance.getActivity().getCoding().forEach(coding -> add(dele, "Handling", coding.getCode()));
			}
			add(dele, "Tidspunkt", provenance.hasOccurredDateTimeType()
					? provenance.getOccurredDateTimeType().getValueAsString() : null);
			provenance.getTarget().forEach(target -> add(dele, "Vedrører", reference(target)));
			provenance.getAgent().forEach(agent -> add(dele, "Udført af", reference(agent.hasWho() ? agent.getWho() : null)));
			provenance.getEntity().forEach(entity -> add(dele, "Entitet", reference(entity.hasWhat() ? entity.getWhat() : null),
					entity.hasRole() ? entity.getRole().toCode() : null));
		}
		else if (resource instanceof OperationOutcome outcome) {
			outcome.getIssue().forEach(issue -> dele.add(issue.getSeverity().toCode() + ": "
					+ (issue.hasDiagnostics() ? issue.getDiagnostics() : issue.getDetails().getText())));
		}
		return dele;
	}

	private static void describeMessageHeader(MessageHeader header, List<String> dele) {
		if (header.hasEvent()) {
			add(dele, "Beskedtype", header.getEvent() instanceof Coding coding ? coding.getCode() : header.getEvent().primitiveValue());
		}
		add(dele, "Afsender", reference(header.hasSender() ? header.getSender() : null));
		add(dele, "Afsenderens endpoint", header.hasSource() ? header.getSource().getEndpoint() : null);
		header.getDestination().forEach(destination -> add(dele, "Modtager",
				present(reference(destination.hasReceiver() ? destination.getReceiver() : null), destination.getEndpoint()),
				destinationUse(destination)));
		header.getFocus().forEach(focus -> add(dele, "Fokus", reference(focus)));
		if (header.hasResponse()) {
			MessageHeader.MessageHeaderResponseComponent response = header.getResponse();
			add(dele, "Svar på", response.getIdentifier(), response.hasCode() ? response.getCode().toCode() : null);
			add(dele, "Detaljer", reference(response.hasDetails() ? response.getDetails() : null));
		}
	}

	private static String destinationUse(MessageHeader.MessageDestinationComponent destination) {
		Extension use = destination.getExtensionByUrl(EXT_DESTINATION_USE);
		return use != null && use.getValue() instanceof Coding coding ? coding.getCode() : null;
	}

	private static void describeCommunication(Communication communication, List<String> dele) {
		add(dele, "Status", communication.hasStatus() ? communication.getStatus().toCode() : null);
		communication.getCategory().forEach(kategori -> kategori.getCoding()
				.forEach(coding -> add(dele, "Kategori", coding.getCode())));
		add(dele, "Prioritet", communication.hasPriority() ? communication.getPriority().toCode() : null);
		add(dele, "Emne", communication.hasTopic() ? communication.getTopic().getText() : null);
		add(dele, "Patient", reference(communication.hasSubject() ? communication.getSubject() : null));
		add(dele, "Forløb", reference(communication.hasEncounter() ? communication.getEncounter() : null));
		communication.getExtensionsByUrl(EXT_SENDER).forEach(sender -> add(dele, "Specifik afsender",
				sender.getValue() instanceof Reference reference ? reference(reference) : null));
		communication.getRecipient().forEach(recipient -> add(dele, "Specifik modtager", reference(recipient)));
		communication.getPayload().forEach(payload -> dele.add(payloadText(payload)));
	}

	private static String payloadText(Communication.CommunicationPayloadComponent payload) {
		List<String> linjer = new ArrayList<>();
		if (payload.hasContentStringType()) {
			add(linjer, "Tekst", payload.getContentStringType().getValue());
		}
		else if (payload.hasContentAttachment()) {
			Attachment bilag = payload.getContentAttachment();
			add(linjer, "Bilag", bilag.getTitle());
			add(linjer, "Type", bilag.getContentType());
			add(linjer, "Oprettet", bilag.hasCreation() ? bilag.getCreationElement().getValueAsString() : null);
			add(linjer, "Link", bilag.getUrl());
		}
		for (Extension extension : payload.getExtension()) {
			if (extension.getValue() instanceof DateTimeType dato) {
				add(linjer, "Dato", dato.getValueAsString());
			}
			else if (extension.getValue() instanceof Reference forfatter) {
				add(linjer, "Forfatter", reference(forfatter));
			}
			else if (extension.getValue() instanceof ContactPoint kontakt) {
				addContact(linjer, kontakt);
			}
		}
		return String.join("\n", linjer);
	}

	private static void addContact(List<String> dele, ContactPoint kontakt) {
		add(dele, "Kontakt", kontakt.getValue(), kontakt.hasSystem() ? kontakt.getSystem().toCode() : null,
				kontakt.hasUse() ? kontakt.getUse().toCode() : null);
	}

	/** Et navneled med data-absent-reason har ingen værdi, kun en extension. */
	protected static String name(HumanName name) {
		List<String> dele = new ArrayList<>();
		name.getGiven().forEach(given -> dele.add(given.getValue()));
		dele.add(name.getFamily());
		String navn = dele.stream().filter(del -> del != null && !del.isBlank()).collect(Collectors.joining(" "));
		return navn.isEmpty() ? name.getText() : navn;
	}

	private static String address(Address address) {
		List<String> dele = new ArrayList<>();
		address.getLine().forEach(line -> dele.add(line.getValue()));
		dele.add(Stream.of(address.getPostalCode(), address.getCity()).filter(Objects::nonNull).collect(Collectors.joining(" ")));
		String adresse = present(dele.toArray(String[]::new));
		return adresse.isEmpty() ? address.getText() : adresse;
	}

	private static String reference(Reference reference) {
		if (reference == null) {
			return null;
		}
		return present(reference.getReference(), reference.hasIdentifier() ? reference.getIdentifier().getValue() : null);
	}

	/** {@code Etiket (kvalifikator): værdi}, eller intet når værdien mangler. */
	private static void add(List<String> dele, String label, String value, String... qualifiers) {
		if (value == null || value.isBlank()) {
			return;
		}
		String qualifier = present(qualifiers);
		dele.add(label + (qualifier.isEmpty() ? "" : " (" + qualifier + ")") + ": " + value);
	}

	private static String present(String... values) {
		return Arrays.stream(values).filter(value -> value != null && !value.isBlank()).collect(Collectors.joining(", "));
	}

	// ── Identifier extraction ───────────────────────────────────────────────

	protected static String extractIdentifier(Organization org, String system) {
		return org.getIdentifier().stream()
				.filter(id -> system.equals(id.getSystem()))
				.map(Identifier::getValue)
				.findFirst()
				.orElse(null);
	}

	// ── Serialization ───────────────────────────────────────────────────────

	public String toXml(Bundle bundle) {
		return fhirContext.newXmlParser().setPrettyPrint(true).encodeResourceToString(bundle);
	}

	public Bundle fromXml(String xml) {
		return fhirContext.newXmlParser().parseResource(Bundle.class, xml);
	}

}
