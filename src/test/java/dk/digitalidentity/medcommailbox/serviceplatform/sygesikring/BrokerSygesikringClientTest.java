package dk.digitalidentity.medcommailbox.serviceplatform.sygesikring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.ObjectFactory;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.ServiceplatformFault;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.ServiceplatformFaultType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesPayloadRequestType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesPayloadResponseType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesRequestType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesResponseType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.YderType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.callcontext.CallContextType;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.ws.WebServiceException;
import java.io.StringWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class BrokerSygesikringClientTest {

	private static final String BROKER_URL = "http://broker.local";
	private static final String FORWARD_URL = BROKER_URL + "/v1/soap/forward";
	private static final String API_KEY = "ak_test_123";
	private static final String SP_ENDPOINT = "https://exttest.serviceplatformen.dk/service/Sygesikring/Opslag/3";
	private static final String USER_UUID = "31cf7b18-7c34-4e1f-bf90-43d3a4a1ab2d";
	private static final String CPR = "0101011234";
	private static final String SOAP_ACTION = "http://serviceplatformen.dk/xml/wsdl/soap11/Sygesikring/Sygesikringsoplysninger/3/SygesikringsoplysningerLaes";

	// JAXBContext.newInstance scanner classpath og er dyr — oprettes én gang for alle tests
	private static final JAXBContext JAXB_CONTEXT = createJaxbContext();

	private MockRestServiceServer server;
	private BrokerSygesikringClient client;

	private final ObjectFactory objectFactory = new ObjectFactory();

	private static JAXBContext createJaxbContext() {
		try {
			return JAXBContext.newInstance(
					ObjectFactory.class,
					dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.callcontext.ObjectFactory.class,
					dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.invocationcontext.ObjectFactory.class);
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	@BeforeEach
	void setUp() {
		RestClient.Builder builder = RestClient.builder().baseUrl(BROKER_URL);
		server = MockRestServiceServer.bindTo(builder).build();
		client = new BrokerSygesikringClient(builder.build(), API_KEY, SP_ENDPOINT);
	}

	@Test
	void sendsUnsignedEnvelopeWithBrokerHeaders() throws Exception {
		server.expect(requestTo(FORWARD_URL))
				.andExpect(method(HttpMethod.POST))
				.andExpect(header(BrokerSygesikringClient.HEADER_API_KEY, API_KEY))
				.andExpect(header(BrokerSygesikringClient.HEADER_TARGET_SERVICE, BrokerSygesikringClient.TARGET_SERVICE))
				.andExpect(header(BrokerSygesikringClient.HEADER_CALLER_IDENTIFIER, USER_UUID))
				.andExpect(header("SOAPAction", "\"" + SOAP_ACTION + "\""))
				.andExpect(content().contentType("text/xml;charset=utf-8"))
				.andExpect(content().string(allOf(
						// SF0830-payload + WS-Addressing (kræves af policies.wsdl)
						containsString("SygesikringsoplysningerLaesRequest"),
						containsString(CPR),
						containsString(USER_UUID),
						containsString(SOAP_ACTION),
						containsString("http://www.w3.org/2005/08/addressing"),
						containsString(SP_ENDPOINT),
						// usigneret: broker'en tilføjer selv Security + Liberty Framework
						not(containsString("Security")),
						not(containsString("urn:liberty")))))
				.andRespond(withSuccess(successEnvelope("012345", "Testlægehuset"), MediaType.TEXT_XML));

		SygesikringsoplysningerLaesResponseType response = client.sygesikringsoplysningerLaes(request(USER_UUID));

		assertThat(response.getResponse().getNuvaerendeYder().getYdernrYder()).isEqualTo("012345");
		assertThat(response.getResponse().getNuvaerendeYder().getPrakBetegn()).isEqualTo("Testlægehuset");
		server.verify();
	}

	@Test
	void omitsCallerIdentifierWhenNoCallContext() throws Exception {
		server.expect(requestTo(FORWARD_URL))
				.andExpect(headerDoesNotExist(BrokerSygesikringClient.HEADER_CALLER_IDENTIFIER))
				.andRespond(withSuccess(successEnvelope("012345", "Testlægehuset"), MediaType.TEXT_XML));

		SygesikringsoplysningerLaesRequestType request = request(USER_UUID);
		request.setCallContext(null);

		client.sygesikringsoplysningerLaes(request);
		server.verify();
	}

	@Test
	void soapFaultWithServiceplatformDetail_throwsServiceplatformFault() throws Exception {
		server.expect(requestTo(FORWARD_URL))
				.andRespond(withSuccess(serviceplatformFaultEnvelope("Fejl i anvendelse"), MediaType.TEXT_XML));

		assertThatThrownBy(() -> client.sygesikringsoplysningerLaes(request(USER_UUID)))
				.isInstanceOf(ServiceplatformFault.class)
				.hasMessageContaining("Fejl i anvendelse")
				.satisfies(e -> assertThat(((ServiceplatformFault) e).getFaultInfo()).isNotNull());
	}

	@Test
	void genericSoapFault_throwsWebServiceExceptionWithFaultText() {
		String fault = """
				<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">
				  <soap:Body>
				    <soap:Fault>
				      <faultcode>soap:Server</faultcode>
				      <faultstring>Intern fejl i Serviceplatformen</faultstring>
				    </soap:Fault>
				  </soap:Body>
				</soap:Envelope>""";
		server.expect(requestTo(FORWARD_URL)).andRespond(withSuccess(fault, MediaType.TEXT_XML));

		assertThatThrownBy(() -> client.sygesikringsoplysningerLaes(request(USER_UUID)))
				.isInstanceOf(WebServiceException.class)
				.hasMessageContaining("Intern fejl i Serviceplatformen");
	}

	@Test
	void soap12Fault_throwsWebServiceExceptionWithReasonText() {
		// Broker'en forwarder svaret urørt, så et SOAP 1.2-fault-format skal også kunne læses
		String fault = """
				<soap:Envelope xmlns:soap="http://www.w3.org/2003/05/soap-envelope">
				  <soap:Body>
				    <soap:Fault>
				      <soap:Code><soap:Value>soap:Receiver</soap:Value></soap:Code>
				      <soap:Reason><soap:Text xml:lang="da">Intern fejl (SOAP 1.2)</soap:Text></soap:Reason>
				    </soap:Fault>
				  </soap:Body>
				</soap:Envelope>""";
		server.expect(requestTo(FORWARD_URL)).andRespond(withSuccess(fault, MediaType.parseMediaType("application/soap+xml")));

		assertThatThrownBy(() -> client.sygesikringsoplysningerLaes(request(USER_UUID)))
				.isInstanceOf(WebServiceException.class)
				.hasMessageContaining("Intern fejl (SOAP 1.2)");
	}

	@Test
	void brokerProblemJson_throwsWebServiceExceptionWithStatusAndBody() {
		server.expect(requestTo(FORWARD_URL))
				.andRespond(withStatus(HttpStatus.UNAUTHORIZED)
						.contentType(MediaType.APPLICATION_PROBLEM_JSON)
						.body("{\"type\":\"errors/unauthenticated\",\"detail\":\"Unknown API key\"}"));

		assertThatThrownBy(() -> client.sygesikringsoplysningerLaes(request(USER_UUID)))
				.isInstanceOf(WebServiceException.class)
				.hasMessageContaining("401")
				.hasMessageContaining("errors/unauthenticated");
	}

	@Test
	void brokerErrorWithEmptyBody_throwsWebServiceExceptionWithStatus() {
		// Fx en LB/gateway foran broker'en der svarer uden problem+json-body —
		// fejlbeskeden skal stadig være brugbar (status + requestId)
		server.expect(requestTo(FORWARD_URL)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

		assertThatThrownBy(() -> client.sygesikringsoplysningerLaes(request(USER_UUID)))
				.isInstanceOf(WebServiceException.class)
				.hasMessageContaining("502")
				.hasMessageContaining("requestId");
	}

	@Test
	void oversizedResponse_throwsWebServiceExceptionWithoutReadingFurther() {
		// 1 MB + 1 byte — lige over loftet
		byte[] oversized = new byte[1024 * 1024 + 1];
		java.util.Arrays.fill(oversized, (byte) 'x');
		server.expect(requestTo(FORWARD_URL)).andRespond(withSuccess(oversized, MediaType.TEXT_XML));

		assertThatThrownBy(() -> client.sygesikringsoplysningerLaes(request(USER_UUID)))
				.isInstanceOf(WebServiceException.class)
				.hasMessageContaining("exceeds");
	}

	@Test
	void unparseableResponse_throwsWebServiceException() {
		server.expect(requestTo(FORWARD_URL))
				.andRespond(withSuccess("not xml at all", MediaType.TEXT_XML));

		assertThatThrownBy(() -> client.sygesikringsoplysningerLaes(request(USER_UUID)))
				.isInstanceOf(WebServiceException.class)
				.hasMessageContaining("Could not parse");
	}

	// --- helpers ---

	private SygesikringsoplysningerLaesRequestType request(String userUuid) {
		SygesikringsoplysningerLaesPayloadRequestType payload = new SygesikringsoplysningerLaesPayloadRequestType();
		payload.setPNR(CPR);

		CallContextType callContext = new CallContextType();
		callContext.setOnBehalfOfUser(userUuid);

		SygesikringsoplysningerLaesRequestType request = new SygesikringsoplysningerLaesRequestType();
		request.setCallContext(callContext);
		request.setRequest(payload);
		return request;
	}

	// Marshaller payloads med samme JAXB-typer som klienten, så fixtures
	// altid matcher det skema Serviceplatformen reelt svarer med.
	private String successEnvelope(String ydernummer, String praksisbetegnelse) throws Exception {
		YderType yder = new YderType();
		yder.setYdernrYder(ydernummer);
		yder.setPrakBetegn(praksisbetegnelse);

		SygesikringsoplysningerLaesPayloadResponseType payload = new SygesikringsoplysningerLaesPayloadResponseType();
		payload.setNuvaerendeYder(yder);

		SygesikringsoplysningerLaesResponseType response = new SygesikringsoplysningerLaesResponseType();
		response.setResponse(payload);

		return soap11Envelope(marshalFragment(objectFactory.createSygesikringsoplysningerLaesResponse(response)));
	}

	// Bemærk: faultString/detail interpoleres uden XML-escaping — kald kun med XML-sikre værdier
	private String serviceplatformFaultEnvelope(String faultString) throws Exception {
		String detail = marshalFragment(objectFactory.createServiceplatformFault(new ServiceplatformFaultType()));
		return soap11Envelope("""
				<soap:Fault xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">
				  <faultcode>soap:Server</faultcode>
				  <faultstring>%s</faultstring>
				  <detail>%s</detail>
				</soap:Fault>""".formatted(faultString, detail));
	}

	private String soap11Envelope(String bodyContent) {
		return """
				<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">
				  <soap:Header/>
				  <soap:Body>%s</soap:Body>
				</soap:Envelope>""".formatted(bodyContent);
	}

	private String marshalFragment(Object jaxbElement) throws Exception {
		Marshaller marshaller = JAXB_CONTEXT.createMarshaller();
		marshaller.setProperty(Marshaller.JAXB_FRAGMENT, true);
		StringWriter writer = new StringWriter();
		marshaller.marshal(jaxbElement, writer);
		return writer.toString();
	}
}
