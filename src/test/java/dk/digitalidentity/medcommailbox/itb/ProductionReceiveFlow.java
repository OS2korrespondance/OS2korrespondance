package dk.digitalidentity.medcommailbox.itb;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.mapper.FhirAcknowledgementMapper;
import dk.digitalidentity.medcommailbox.mapper.FhirCareCommunicationMapper;
import dk.digitalidentity.medcommailbox.model.entity.Inbox;
import dk.digitalidentity.medcommailbox.service.FailedS3KeyService;
import dk.digitalidentity.medcommailbox.service.FhirAcknowledgementService;
import dk.digitalidentity.medcommailbox.service.FhirProfileValidationService;
import dk.digitalidentity.medcommailbox.service.InboxSubscriberService;
import dk.digitalidentity.medcommailbox.service.MailService;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.service.MedcomLogService;
import dk.digitalidentity.medcommailbox.service.MedcomSenderService;
import dk.digitalidentity.medcommailbox.service.RecipientService;
import dk.digitalidentity.medcommailbox.service.S3Service;
import dk.digitalidentity.medcommailbox.service.receivers.FhirMailReceiver;
import dk.digitalidentity.medcommailbox.service.receivers.MedcomReceiver;
import org.hl7.fhir.r4.model.Bundle;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The application's own receive path, wired up so a test can drive it.
 * <p>
 * The point is what the ITB driver hands to the test bed. Calling the mappers directly would prove
 * that we <em>can</em> build a conformant acknowledgement; it would not prove that the application
 * builds one when a message arrives. That gap is not academic — {@code resolveAckSender} silently
 * failed to resolve the test bed's reference style and sent no acknowledgement at all, and every
 * mapper test passed throughout. So the acknowledgement ITB judges comes from
 * {@link FhirMailReceiver#handle} here, captured on its way to the out directory.
 * <p>
 * Real: the receiver, {@link FhirAcknowledgementService}, both mappers,
 * {@link FhirProfileValidationService} and the configuration. Faked: persistence, S3 and event
 * publishing. So this covers message handling — duplicate detection, receiver lookup, profile
 * validation, acknowledgement building and dispatch — but not the storage and scheduling around it.
 * A Testcontainers-backed test would close the rest.
 * <p>
 * Needs JDK 21, the version the project targets: Mockito 5.14 cannot instrument classes on JDK 25.
 */
final class ProductionReceiveFlow {

	/** Everything the flow writes to the out directory during one {@link #acknowledge} call. */
	private final List<String> dispatched = new ArrayList<>();

	private final MedcomMailboxConfiguration config;
	private final FhirCareCommunicationMapper careCommunicationMapper;
	private final FhirMailReceiver receiver;

	ProductionReceiveFlow(FhirContext fhirContext, Sender ourself) {
		config = new MedcomMailboxConfiguration();
		config.setFhirEnabled(true);
		config.setFhirValidateIncoming(true);
		config.setSenders(List.of(ourself));
		config.getS3().setBucketName("itb");
		config.getS3().setInDirectory("medcom/in");
		config.getS3().setOutDirectory("medcom/out");
		config.getS3().setBinDirectory("medcom/bin");
		config.getS3().setArchiveDirectory("medcom/archive");

		careCommunicationMapper = new FhirCareCommunicationMapper(fhirContext);

		S3Service s3Service = mock(S3Service.class);
		doAnswer(invocation -> {
			dispatched.add(new String(invocation.getArgument(2, byte[].class), StandardCharsets.UTF_8));
			return invocation.getArgument(1, String.class);
		}).when(s3Service).upload(eq("medcom/out"), anyString(), any());

		MailService mailService = mock(MailService.class);
		MedcomLogService logService = mock(MedcomLogService.class);

		// setMessage/messageOf gemmer beskeden i S3 når den er stor; her er den altid lille.
		doAnswer(invocation -> {
			invocation.getArgument(0, MedcomLog.class).setMailXml(invocation.getArgument(1, String.class));
			return null;
		}).when(logService).setMessage(any(), any());
		when(logService.messageOf(any())).thenAnswer(
				invocation -> invocation.getArgument(0, MedcomLog.class).getMailXml());
		RecipientService recipientService = mock(RecipientService.class);
		InboxSubscriberService subscriberService = mock(InboxSubscriberService.class);

		// The three the flow reads back from rather than only writing to.
		when(mailService.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
		when(recipientService.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
		when(subscriberService.getOrCreateInbox(anyString())).thenReturn(new Inbox());

		FhirAcknowledgementService acknowledgementService = new FhirAcknowledgementService(
				new FhirAcknowledgementMapper(fhirContext), fhirContext, s3Service, config,
				logService, mock(FailedS3KeyService.class));

		receiver = new FhirMailReceiver(config, careCommunicationMapper, acknowledgementService,
				new FhirProfileValidationService(fhirContext), mailService, logService, recipientService,
				s3Service, subscriberService, mock(MedcomSenderService.class),
				mock(dk.digitalidentity.medcommailbox.service.BinaryMessageService.class), event -> { });
	}

	/**
	 * Feeds a message through the receive path and returns the acknowledgement the application put in
	 * the out directory.
	 *
	 * @throws AssertionError if the receiver declines the message, or produces no acknowledgement —
	 *         the failure mode that was invisible before, since nothing throws when the receive flow
	 *         quietly gives up
	 */
	String acknowledge(String messageXml) {
		Bundle bundle = careCommunicationMapper.parseBundle(messageXml);
		MedcomReceiver.MedcomXml message = MedcomReceiver.MedcomXml.builder()
				.fileContents(messageXml.getBytes(StandardCharsets.UTF_8))
				.s3Key(config.getS3().getInDirectory() + "/itb-" + UUID.randomUUID() + ".xml")
				.parsedValue(bundle)
				.build();

		if (!receiver.supports(message)) {
			throw new AssertionError("FhirMailReceiver does not claim the message — it would never be handled");
		}

		dispatched.clear();
		receiver.handle(message);

		if (dispatched.isEmpty()) {
			throw new AssertionError("The receive flow wrote no acknowledgement to " + config.getS3().getOutDirectory()
					+ ". It gave up somewhere without throwing — see the logged reason.");
		}
		if (dispatched.size() > 1) {
			throw new AssertionError("The receive flow wrote " + dispatched.size()
					+ " acknowledgements for one message; expected exactly one.");
		}
		return dispatched.getFirst();
	}

}
