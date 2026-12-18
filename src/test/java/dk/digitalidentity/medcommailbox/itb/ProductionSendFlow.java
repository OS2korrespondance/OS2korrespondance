package dk.digitalidentity.medcommailbox.itb;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.dao.MailDao;
import dk.digitalidentity.medcommailbox.mapper.EmessageMapper;
import dk.digitalidentity.medcommailbox.mapper.FhirCareCommunicationMapper;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.service.BinaryService;
import dk.digitalidentity.medcommailbox.service.MailService;
import dk.digitalidentity.medcommailbox.service.MailThreadService;
import dk.digitalidentity.medcommailbox.service.FhirProfileValidationService;
import dk.digitalidentity.medcommailbox.service.MedcomLogService;
import dk.digitalidentity.medcommailbox.service.MedcomSenderService;
import dk.digitalidentity.medcommailbox.service.S3Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The application's own send path, wired up so a test can drive it — the mirror of
 * {@link ProductionReceiveFlow}.
 * <p>
 * Same reasoning: what ITB judges has to be what the application produces. Building a bundle from
 * the mapper and posting that would prove we <em>can</em> compose a conformant CareCommunication,
 * not that pressing send in the application composes one. So the message comes out of
 * {@link MedcomSenderService#sendMessage}, captured on its way to the out directory.
 * <p>
 * Real: the sender service, the CareCommunication mapper and the configuration. Faked: persistence,
 * S3 and the OIOXML mapper the FHIR path never touches. Attachments are therefore limited to what a
 * fake S3 can serve — see {@link #withStoredAttachment}.
 * <p>
 * Needs JDK 21: Mockito 5.14 cannot instrument classes on JDK 25.
 */
final class ProductionSendFlow {

	/** Everything the flow writes to the out directory during one {@link #send} call. */
	private final List<String> dispatched = new ArrayList<>();

	private final MedcomMailboxConfiguration config;
	private final MedcomSenderService senderService;
	private final MedcomLogService logService;
	private final S3Service s3Service;

	ProductionSendFlow(FhirContext fhirContext, Sender ourself) {
		config = new MedcomMailboxConfiguration();
		config.setFhirEnabled(true);
		config.setSenders(List.of(ourself));
		config.getS3().setBucketName("itb");
		config.getS3().setInDirectory("medcom/in");
		config.getS3().setOutDirectory("medcom/out");
		config.getS3().setBinDirectory("medcom/bin");
		config.getS3().setArchiveDirectory("medcom/archive");

		s3Service = mock(S3Service.class);
		doAnswer(invocation -> {
			dispatched.add(new String(invocation.getArgument(2, byte[].class), StandardCharsets.UTF_8));
			return invocation.getArgument(1, String.class);
		}).when(s3Service).upload(eq("medcom/out"), anyString(), any());

		logService = mock(MedcomLogService.class);

		// setMessage/messageOf gemmer beskeden i S3 når den er stor; her er den altid lille.
		doAnswer(invocation -> {
			invocation.getArgument(0, MedcomLog.class).setMailXml(invocation.getArgument(1, String.class));
			return null;
		}).when(logService).setMessage(any(), any());
		when(logService.messageOf(any())).thenAnswer(
				invocation -> invocation.getArgument(0, MedcomLog.class).getMailXml());

		senderService = new MedcomSenderService(
				mock(EmessageMapper.class),
				new FhirCareCommunicationMapper(fhirContext),
				fhirContext,
				s3Service,
				logService,
				mock(MailService.class),
				config,
				new FhirProfileValidationService(fhirContext),
				new MailThreadService(mock(MailDao.class)),
				mock(BinaryService.class));
	}

	/**
	 * Sends a draft and returns the message the application put in the out directory.
	 *
	 * @throws AssertionError if the flow produced no message, or more than one
	 */
	String send(Mail draft, Sender sender) {
		dispatched.clear();
		senderService.sendMessage(draft, sender);

		if (dispatched.isEmpty()) {
			throw new AssertionError("The send flow wrote no message to " + config.getS3().getOutDirectory()
					+ ". It gave up somewhere without throwing — see the logged reason.");
		}
		if (dispatched.size() > 1) {
			throw new AssertionError("The send flow wrote " + dispatched.size()
					+ " messages for one draft; expected exactly one.");
		}
		return dispatched.getFirst();
	}

	/**
	 * Makes a previously sent or received message available to the flow, so a reply or a forward can
	 * find the bundle it builds on. The real flow reads it from the MedCom log by envelope and letter
	 * identifier, which is exactly what {@code answerTo} and {@code forwardedFrom} carry.
	 */
	void withPreviousMessage(Mail previous, String bundleXml) {
		MedcomLog log = new MedcomLog();
		log.setMailXml(bundleXml);
		when(logService.getByEnvelopeIdentifierAndLetterIdentifier(
				previous.getEnvelopeIdentifier(), previous.getLetterIdentifier()))
				.thenReturn(Optional.of(log));
	}

	/** Serves attachment bytes for the given S3 key, as the real bin directory would. */
	void withStoredAttachment(String s3Key, byte[] contents) {
		try {
			when(s3Service.downloadBytes(s3Key)).thenReturn(contents);
		}
		catch (Exception e) {
			throw new IllegalStateException("Cannot stub the attachment download", e);
		}
	}

}
