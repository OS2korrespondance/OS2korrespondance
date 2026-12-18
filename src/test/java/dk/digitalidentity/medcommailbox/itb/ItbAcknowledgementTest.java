package dk.digitalidentity.medcommailbox.itb;

import ca.uhn.fhir.context.FhirContext;
import dk.digitalidentity.medcommailbox.mapper.FhirAcknowledgementMapper;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.MessageHeader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code ack-send-suite-CC} test cases: ITB hands us a CareCommunication and we answer with an
 * acknowledgement.
 * <p>
 * Skipped unless ITB is configured on this machine — see {@link ItbConfig}. It talks to a remote
 * service and creates a real test session visible under "My test sessions", so it is not part of the
 * ordinary build on CI. Needs JDK 21, see {@link ProductionReceiveFlow}.
 * <p>
 * The three AR test cases in this suite are deliberately absent. AR means "technical error at the
 * receiver, send the same message again", which our pull-based receive flow has no use for: a
 * transient problem is answered by leaving the file for the next run, not by a protocol message. The
 * send protocol marks the step {@code [optional]}, and ITB's own conformance statement for this
 * suite reports nothing outstanding with only these two run.
 */
@EnabledIf("dk.digitalidentity.medcommailbox.itb.ItbConfig#isConfigured")
class ItbAcknowledgementTest {

	private static ItbConfig config;
	private static ItbTestCaseRunner runner;
	private static FhirAcknowledgementMapper ackMapper;
	private static ProductionReceiveFlow receiveFlow;

	@BeforeAll
	static void setUp() {
		config = ItbConfig.loadOrNull();
		runner = new ItbTestCaseRunner(new ItbClient(config.baseUrl(), config.apiKey()));

		FhirContext fhirContext = FhirContext.forR4();
		ackMapper = new FhirAcknowledgementMapper(fhirContext);
		receiveFlow = new ProductionReceiveFlow(fhirContext, config.sender());
	}

	/** ITB hands us a conformant CareCommunication and expects a positive acknowledgement. */
	@Test
	void ackOkCc() {
		runner.run("ack-ok-cc", instructions -> acknowledge(instructions, MessageHeader.ResponseType.OK));
	}

	/**
	 * ITB hands us a CareCommunication with a planted defect and expects a fatal-error
	 * acknowledgement carrying a coded reason.
	 * <p>
	 * Nothing here decides that the message is bad or which code fits — the receive flow validates it
	 * against the profiles and classifies the errors itself.
	 */
	@Test
	void ackAeCc() {
		runner.run("ack-ae-cc", instructions -> acknowledge(instructions, MessageHeader.ResponseType.FATALERROR));
	}

	// ── Helpers ─────────────────────────────────────────────────────────────

	/**
	 * @param expectedResponse what the application is supposed to decide on its own. Asserted before
	 *        submitting, so a wrong decision reads as such instead of as an ITB profile failure.
	 */
	private static String acknowledge(ItbTestCaseRunner.Instructions instructions,
			MessageHeader.ResponseType expectedResponse) {

		String careCommunicationXml = instructions.message()
				.orElseThrow(() -> new AssertionError("No FHIR Bundle among ITB's instructions: " + instructions.all()));
		requireItbKnowsOurIdentifiers(ackMapper.parseBundle(careCommunicationXml), instructions);

		String acknowledgementXml = receiveFlow.acknowledge(careCommunicationXml);

		MessageHeader.ResponseType response = ackMapper
				.parseAcknowledgement(ackMapper.parseBundle(acknowledgementXml)).responseCode();
		assertThat(response)
				.describedAs("the receive flow's own verdict on ITB's message — exchange in %s",
						instructions.evidenceDirectory().toAbsolutePath())
				.isEqualTo(expectedResponse);

		return acknowledgementXml;
	}

	/**
	 * ITB addresses the CareCommunication it hands out using the test case's own system properties —
	 * {@code ReceiverEAN}, {@code ReceiverName} and {@code ReceiverSOR}, set per test in the ITB
	 * interface. Left empty, the message arrives addressed to nobody, and ITB then compares our
	 * acknowledgement's sender against that blank, which nothing we send can satisfy. Diagnosing that
	 * from the test bed's verdict alone takes a while, so say it plainly.
	 */
	private static void requireItbKnowsOurIdentifiers(Bundle careCommunication,
			ItbTestCaseRunner.Instructions instructions) {

		MessageHeader header = careCommunication.getEntry().stream()
				.map(Bundle.BundleEntryComponent::getResource)
				.filter(MessageHeader.class::isInstance)
				.map(MessageHeader.class::cast)
				.findFirst()
				.orElseThrow(() -> new AssertionError("ITB's CareCommunication has no MessageHeader"));

		String receiverEndpoint = header.getDestinationFirstRep().getEndpoint();
		assertThat(receiverEndpoint)
				.describedAs("""
						ITB sent a CareCommunication addressed to nobody (destination.endpoint '%s'). \
						Set the test case's system properties ReceiverEAN, ReceiverName and ReceiverSOR \
						in %s to the organisation this driver acknowledges as (itb.sender.* in \
						itb.properties, currently %s / %s), then re-run. The exchange is in %s.""",
						receiverEndpoint, config.baseUrl(),
						config.sender().getIdentifier(), config.sender().getEanIdentifier(),
						instructions.evidenceDirectory().toAbsolutePath())
				.doesNotEndWith("#id=");
	}

}
