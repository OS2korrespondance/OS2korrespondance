package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.Sender;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.MessageHeader;
import org.hl7.fhir.r4.model.OperationOutcome;
import org.hl7.fhir.r4.model.Organization;
import org.hl7.fhir.r4.model.Provenance;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.ResourceType;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

/**
 * Mapper for building and parsing FHIR Acknowledgement Bundles
 * conforming to MedCom Acknowledgement IG v2.0.3.
 *
 * An Acknowledgement Bundle contains:
 * - MessageHeader with response element (ok / fatal-error / transient-error)
 * - Two Provenance resources (one for the original message, one for the acknowledgement)
 * - Two Organization resources (sender and receiver)
 * - Optionally an OperationOutcome (required when response code is not 'ok')
 */
@Slf4j
@Component
public class FhirAcknowledgementMapper extends AbstractFhirMapper {

	private static final String PROFILE_ACK_MESSAGE = "http://medcomfhir.dk/ig/acknowledgement/StructureDefinition/medcom-messaging-acknowledgement";
	private static final String PROFILE_ACK_MESSAGE_HEADER = "http://medcomfhir.dk/ig/acknowledgement/StructureDefinition/medcom-messaging-acknowledgementHeader";
	private static final String PROFILE_ACK_OPERATION_OUTCOME = "http://medcomfhir.dk/ig/acknowledgement/StructureDefinition/medcom-acknowledgement-operationoutcome";

	private static final String EVENT_CODE = "acknowledgement-message";
	private static final String EVENT_DISPLAY = "Acknowledgement Message";
	private static final String ACTIVITY_CODE_ACK = "acknowledgement";
	private static final String ACTIVITY_DISPLAY_ACK = "Acknowledgement message has been sent";

	public FhirAcknowledgementMapper(FhirContext fhirContext) {
		super(fhirContext);
	}

	// ── Data holder for parsed incoming acknowledgement ─────────────────────

	public record IncomingAcknowledgement(
			String originalMessageHeaderId,
			MessageHeader.ResponseType responseCode,
			String errorText,
			String senderEan,
			String senderSor,
			String receiverEan,
			String receiverSor
	) {}

	// ── Build positive acknowledgement ──────────────────────────────────────

	public Bundle buildPositiveAcknowledgement(Bundle originalBundle, Sender sender) {
		return buildAcknowledgement(originalBundle, sender, MessageHeader.ResponseType.OK, null, null);
	}

	// ── Build negative acknowledgement ──────────────────────────────────────

	/**
	 * A fatal-error acknowledgement (AE): the message is broken and resending it unchanged will not
	 * help.
	 *
	 * @param errorCode the coded reason. Optional as far as the profile is concerned — see
	 *        {@link AcknowledgementErrorCode} — but the OperationOutcome itself is not, so pass one
	 *        unless there is a reason not to.
	 * @param errorText the exact error, which the send protocol asks to be as precise as possible
	 */
	public Bundle buildNegativeAcknowledgement(Bundle originalBundle, Sender sender,
			AcknowledgementErrorCode errorCode, String errorText) {
		return buildAcknowledgement(originalBundle, sender, MessageHeader.ResponseType.FATALERROR, errorCode, errorText);
	}

	/**
	 * A transient-error acknowledgement (AR): we could not process the message now, but the sender
	 * may retry it unchanged.
	 */
	public Bundle buildTransientErrorAcknowledgement(Bundle originalBundle, Sender sender,
			AcknowledgementErrorCode errorCode, String errorText) {
		return buildAcknowledgement(originalBundle, sender, MessageHeader.ResponseType.TRANSIENTERROR, errorCode, errorText);
	}

	/**
	 * The Organization a message was addressed to — us, for an incoming message. Empty if the
	 * message has no MessageHeader, no primary destination, or the bundle does not carry the
	 * Organization the destination points at.
	 * <p>
	 * Lives here rather than in the receiving service so that reference resolution happens the one
	 * way it should; see {@link AbstractFhirMapper#findReferenced}.
	 */
	public Optional<Organization> findReceiverOrganization(Bundle bundle) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(MessageHeader.class::isInstance)
				.map(MessageHeader.class::cast)
				.findFirst()
				.filter(MessageHeader::hasDestination)
				.map(header -> header.getDestinationFirstRep().getReceiver())
				.flatMap(receiver -> findReferenced(bundle, receiver, Organization.class));
	}

	// ── Parse incoming acknowledgement ──────────────────────────────────────

	public IncomingAcknowledgement parseAcknowledgement(Bundle bundle) {
		MessageHeader messageHeader = findResource(bundle, MessageHeader.class);
		MessageHeader.MessageHeaderResponseComponent response = messageHeader.getResponse();

		String errorText = null;
		if (response.hasDetails()) {
			OperationOutcome outcome = resolveReference(bundle, response.getDetails(), OperationOutcome.class);
			if (outcome.hasIssue()) {
				OperationOutcome.OperationOutcomeIssueComponent issue = outcome.getIssueFirstRep();
				errorText = issue.getDiagnostics();
				if (errorText == null && issue.hasDetails() && issue.getDetails().hasText()) {
					errorText = issue.getDetails().getText();
				}
			}
		}

		String senderEan = null;
		String senderSor = null;
		String receiverEan = null;
		String receiverSor = null;

		if (messageHeader.hasSender()) {
			Organization senderOrg = resolveReference(bundle, messageHeader.getSender(), Organization.class);
			senderEan = extractIdentifier(senderOrg, SYSTEM_GLN);
			senderSor = extractIdentifier(senderOrg, SYSTEM_SOR);
		}
		if (messageHeader.hasDestination()) {
			Reference receiverRef = messageHeader.getDestinationFirstRep().getReceiver();
			if (receiverRef != null) {
				Organization receiverOrg = resolveReference(bundle, receiverRef, Organization.class);
				receiverEan = extractIdentifier(receiverOrg, SYSTEM_GLN);
				receiverSor = extractIdentifier(receiverOrg, SYSTEM_SOR);
			}
		}

		return new IncomingAcknowledgement(
				response.getIdentifier(),
				response.getCode(),
				errorText,
				senderEan,
				senderSor,
				receiverEan,
				receiverSor
		);
	}

	// ── Core build logic ────────────────────────────────────────────────────

	private Bundle buildAcknowledgement(Bundle originalBundle, Sender sender, MessageHeader.ResponseType responseCode,
			AcknowledgementErrorCode errorCode, String errorText) {
		ZonedDateTime now = ZonedDateTime.now(ZoneId.of("Europe/Copenhagen"));
		Date timestamp = Date.from(now.toInstant());

		MessageHeader originalMessageHeader = findResource(originalBundle, MessageHeader.class);
		String originalMessageHeaderId = logicalId(originalMessageHeader);
		Organization originalSenderOrg = resolveReference(originalBundle, originalMessageHeader.getSender(), Organization.class);
		String originalSenderSor = extractIdentifier(originalSenderOrg, SYSTEM_SOR);
		String originalSenderEan = extractIdentifier(originalSenderOrg, SYSTEM_GLN);
		String originalSenderName = originalSenderOrg.hasName() ? originalSenderOrg.getName() : null;

		Optional<Provenance> acknowledgedProvenance = acknowledgedProvenance(originalBundle, originalMessageHeaderId);
		String originalActivityCode = originalActivityCode(acknowledgedProvenance);

		String ackMessageHeaderId = UUID.randomUUID().toString();
		String senderOrgId = UUID.randomUUID().toString();
		String receiverOrgId = UUID.randomUUID().toString();
		String originalProvenanceId = UUID.randomUUID().toString();
		String ackProvenanceId = UUID.randomUUID().toString();

		Organization ackSenderOrg = buildOrganization(senderOrgId, sender.getEanIdentifier(), sender.getSorIdentifier(), sender.getOrganisationName());
		Organization ackReceiverOrg = buildOrganization(receiverOrgId, originalSenderEan, originalSenderSor, originalSenderName);

		MessageHeader messageHeader = buildAckMessageHeader(
				ackMessageHeaderId, senderOrgId, receiverOrgId,
				sender.getSorIdentifier(), originalSenderSor,
				originalMessageHeaderId, responseCode
		);

		String operationOutcomeId = null;
		OperationOutcome operationOutcome = null;
		if (responseCode != MessageHeader.ResponseType.OK) {
			operationOutcomeId = UUID.randomUUID().toString();
			operationOutcome = buildOperationOutcome(operationOutcomeId, responseCode, errorCode, errorText);
			messageHeader.getResponse().setDetails(ref(ResourceType.OperationOutcome, operationOutcomeId));
		}

		// Carries over the acknowledged message's own provenance; its MessageHeader is not in this
		// bundle, hence the external reference. No display on the carried-over activity — see
		// originalActivityCode.
		Provenance originalProvenance = buildProvenance(
				originalProvenanceId, messageHeaderRef(originalMessageHeaderId), receiverOrgId,
				originalActivityCode, null, timestamp, null
		);
		acknowledgedProvenance.ifPresent(source -> keepOwnTimestamps(source, originalProvenance));

		Provenance ackProvenance = buildProvenance(
				ackProvenanceId, messageHeaderRef(ackMessageHeaderId), senderOrgId,
				ACTIVITY_CODE_ACK, ACTIVITY_DISPLAY_ACK, timestamp, originalMessageHeaderId
		);

		Bundle bundle = new Bundle();
		bundle.setId(UUID.randomUUID().toString());
		bundle.getMeta().addProfile(PROFILE_ACK_MESSAGE);
		bundle.setType(Bundle.BundleType.MESSAGE);
		bundle.setTimestamp(timestamp);

		addEntry(bundle, ackMessageHeaderId, messageHeader);
		addEntry(bundle, originalProvenanceId, originalProvenance);
		addEntry(bundle, ackProvenanceId, ackProvenance);
		addEntry(bundle, senderOrgId, ackSenderOrg);
		addEntry(bundle, receiverOrgId, ackReceiverOrg);

		if (operationOutcome != null) {
			addEntry(bundle, operationOutcomeId, operationOutcome);
		}

		normalizeInternalReferences(bundle);
		addNarratives(bundle);
		return bundle;
	}

	/**
	 * The Provenance describing the message we are acknowledging.
	 * <p>
	 * Picked by target rather than by position: a message that has been replied to or forwarded
	 * carries the whole thread's Provenance instances, and only one of them describes the step that
	 * produced the message at hand. Falls back to the first, which is all there is to go on when no
	 * target matches.
	 */
	private Optional<Provenance> acknowledgedProvenance(Bundle originalBundle, String messageHeaderId) {
		List<Provenance> provenances = findResources(originalBundle, Provenance.class);
		return provenances.stream()
				.filter(provenance -> provenance.getTarget().stream()
						.anyMatch(target -> messageHeaderId.equals(logicalId(target.getReference()))))
				.findFirst()
				.or(() -> provenances.stream().findFirst());
	}

	/**
	 * The acknowledged message's Provenance keeps the timestamps it arrived with.
	 * <p>
	 * They record when <em>that</em> message was sent, which is not when we answered it. Stamping our
	 * own clock on it — as this used to — makes the acknowledgement claim the original message was
	 * sent in the moment we acknowledged it, and the send protocol asks specifically that these are
	 * held unchanged.
	 */
	private void keepOwnTimestamps(Provenance source, Provenance carriedOver) {
		if (source.hasOccurred()) {
			carriedOver.setOccurred(source.getOccurred().copy());
		}
		if (source.hasRecorded()) {
			carriedOver.setRecorded(source.getRecorded());
		}
	}

	/**
	 * The activity code of the acknowledged message, carried into the acknowledgement's copy of
	 * its provenance. Defaults to {@code new-message} when the message carries no Provenance.
	 * <p>
	 * The code travels without its display name, deliberately. {@code Coding.display} is optional
	 * but validated against the CodeSystem, so a wrong one is an error — and the display belongs to
	 * whoever defined the code, not to us. We cannot look it up for an arbitrary code, and copying
	 * whatever the sender wrote would let their mistake fail our acknowledgement. MedCom's test bed
	 * sends {@code new-message} with no display at all.
	 */
	private String originalActivityCode(Optional<Provenance> acknowledged) {
		return acknowledged
				.filter(Provenance::hasActivity)
				.map(provenance -> provenance.getActivity().getCodingFirstRep())
				.filter(Coding::hasCode)
				.map(Coding::getCode)
				.orElse("new-message");
	}

	// ── Resource builders ───────────────────────────────────────────────────

	private MessageHeader buildAckMessageHeader(String id, String senderOrgId, String receiverOrgId,
			String senderSorId, String receiverSorId,
			String originalMessageHeaderId, MessageHeader.ResponseType responseCode) {
		MessageHeader header = new MessageHeader();
		header.setId(id);
		header.getMeta().addProfile(PROFILE_ACK_MESSAGE_HEADER);
		header.setEvent(new Coding(SYSTEM_EVENT, EVENT_CODE, EVENT_DISPLAY));

		MessageHeader.MessageDestinationComponent destination = header.addDestination();
		destination.addExtension(new Extension(EXT_DESTINATION_USE, new Coding(SYSTEM_DESTINATION_USE, "primary", null)));
		destination.setEndpoint("https://sor2.sum.dsdn.dk/#id=" + receiverSorId);
		destination.setReceiver(ref(ResourceType.Organization, receiverOrgId));

		header.setSender(ref(ResourceType.Organization, senderOrgId));
		header.getSource().setEndpoint("https://sor2.sum.dsdn.dk/#id=" + senderSorId);

		MessageHeader.MessageHeaderResponseComponent response = header.getResponse();
		response.setIdentifier(originalMessageHeaderId);
		response.setCode(responseCode);

		return header;
	}

	/**
	 * The outcome that says why the message was rejected. Built whenever the response code is not
	 * {@code ok}, because invariant {@code medcom-acknowledgement-1} requires one then — even if we
	 * have neither a code nor any text to put in it.
	 * <p>
	 * The reason goes in {@code issue.details}: the category as a coding from
	 * {@code medcom-acknowledgement-issue-details}, the exact error as text. MedCom's own examples
	 * put it there rather than in {@code issue.diagnostics}, and the send protocol asks for the text
	 * to be as precise as possible.
	 */
	private OperationOutcome buildOperationOutcome(String id, MessageHeader.ResponseType responseCode,
			AcknowledgementErrorCode errorCode, String errorText) {
		OperationOutcome outcome = new OperationOutcome();
		outcome.setId(id);
		outcome.getMeta().addProfile(PROFILE_ACK_OPERATION_OUTCOME);

		OperationOutcome.IssueSeverity severity = responseCode == MessageHeader.ResponseType.FATALERROR
				? OperationOutcome.IssueSeverity.ERROR
				: OperationOutcome.IssueSeverity.WARNING;

		OperationOutcome.OperationOutcomeIssueComponent issue = outcome.addIssue();
		issue.setSeverity(severity);
		issue.setCode(errorCode != null ? errorCode.getIssueType() : OperationOutcome.IssueType.STRUCTURE);

		CodeableConcept details = issue.getDetails();
		if (errorCode != null) {
			details.addCoding(new Coding().setSystem(errorCode.getSystem()).setCode(errorCode.getCode()));
		}
		if (errorText != null) {
			details.setText(errorText);
		}

		return outcome;
	}

	/**
	 * @param revisionOfMessageHeaderId the MessageHeader this Provenance revises, or {@code null}.
	 *        The acknowledgement's own Provenance must record the acknowledged message here as an
	 *        entity with role {@code revision} — it is what ties the acknowledgement back to the
	 *        message it answers. ITB asserts it directly:
	 *        {@code Provenance.entity.where(role = 'revision').what.reference = 'MessageHeader/<id>'}.
	 */
	private Provenance buildProvenance(String id, Reference target, String agentOrgId,
			String activityCode, String activityDisplay, Date timestamp, String revisionOfMessageHeaderId) {
		Provenance provenance = new Provenance();
		provenance.setId(id);
		provenance.getMeta().addProfile(PROFILE_PROVENANCE);
		provenance.addTarget(target);
		provenance.setOccurred(new DateTimeType(timestamp));
		provenance.setRecorded(timestamp);
		provenance.setActivity(new CodeableConcept().addCoding(new Coding(SYSTEM_ACTIVITY, activityCode, activityDisplay)));

		if (revisionOfMessageHeaderId != null) {
			Provenance.ProvenanceEntityComponent revision = provenance.addEntity();
			revision.setRole(Provenance.ProvenanceEntityRole.REVISION);
			revision.setWhat(messageHeaderRef(revisionOfMessageHeaderId));
		}

		Provenance.ProvenanceAgentComponent agent = provenance.addAgent();
		agent.setWho(ref(ResourceType.Organization, agentOrgId));

		return provenance;
	}

	// ── Detection helper ────────────────────────────────────────────────────

	public static boolean isAcknowledgement(Bundle bundle) {
		return bundle.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(MessageHeader.class::isInstance)
				.map(MessageHeader.class::cast)
				.findFirst()
				.map(header -> {
					if (header.hasEventCoding()) {
						return EVENT_CODE.equals(header.getEventCoding().getCode());
					}
					return false;
				})
				.orElse(false);
	}
}
