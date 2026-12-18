package dk.digitalidentity.medcommailbox.serviceplatform.sygesikring;

import dk.digitalidentity.medcommailbox.config.properties.Sygesikring;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.ObjectFactory;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.ServiceplatformFault;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.ServiceplatformFaultType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesRequestType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesResponseType;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.ws.WebServiceException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

// Broker-transporten: bygger en USIGNERET SF0830-SOAP-envelope og POSTer den til
// serviceplatform-broker'ens /v1/soap/forward. Broker'en henter KOMBIT-STS-token,
// signerer holder-of-key, tilføjer Liberty Framework-headeren, terminerer mTLS og
// forwarder til Serviceplatformen — så denne klient har hverken keystore, STS-config
// eller WS-Security-afhængigheder.
//
// Envelopen holder paritet med den CXF producerede in-process før broker-migreringen:
// SOAP 1.1 + WS-Addressing (Action/MessageID/To/ReplyTo — SF0830's policies.wsdl kræver
// Addressing), men UDEN sbf:Framework og wsse:Security som broker'en selv tilføjer og signerer.
@Slf4j
public class BrokerSygesikringClient implements SygesikringClient {

	static final String HEADER_API_KEY = "X-Api-Key";
	static final String HEADER_TARGET_SERVICE = "X-Target-Service";
	static final String HEADER_CALLER_IDENTIFIER = "X-Caller-Identifier";
	static final String HEADER_REQUEST_ID = "X-Request-Id";
	static final String FORWARD_PATH = "/v1/soap/forward";
	static final String TARGET_SERVICE = "sf0830";

	private static final String SOAP_ACTION = "http://serviceplatformen.dk/xml/wsdl/soap11/Sygesikring/Sygesikringsoplysninger/3/SygesikringsoplysningerLaes";
	private static final String SOAP11_NS = "http://schemas.xmlsoap.org/soap/envelope/";
	// Bruges KUN i fault-parsing (extractFaultText) — envelopen vi bygger er altid SOAP 1.1
	private static final String SOAP12_NS = "http://www.w3.org/2003/05/soap-envelope";
	private static final String WSA_NS = "http://www.w3.org/2005/08/addressing";
	private static final String WSA_ANONYMOUS = "http://www.w3.org/2005/08/addressing/anonymous";
	private static final String SERVICE_NS = "http://serviceplatformen.dk/xml/wsdl/soap11/Sygesikring/Sygesikringsoplysninger/3/";
	private static final String FAULT_NS = "http://serviceplatformen.dk/xml/schemas/ServiceplatformFault/1/";

	private static final MediaType TEXT_XML_UTF8 = MediaType.parseMediaType("text/xml; charset=utf-8");

	// SF0830-svar er få KB — et svar over denne grænse er aldrig legitimt og afvises
	// frem for at læse en fejlkonfigureret brokers/proxys output ubegrænset ind i heap.
	private static final int MAX_RESPONSE_BYTES = 1024 * 1024;

	// Builders/transformere er ikke trådsikre, og JAXP-spec'en garanterer heller ikke at
	// newDocumentBuilder()/newTransformer() på en DELT factory er det. Derfor er alt
	// tråd-konfineret: hver tråd får sin egen factory + builder/transformer (én SPI-scan
	// per tråd), og instanserne reset()es før genbrug.
	private static final ThreadLocal<DocumentBuilder> ENVELOPE_BUILDER =
			ThreadLocal.withInitial(() -> newBuilder(createEnvelopeFactory()));
	private static final ThreadLocal<DocumentBuilder> PARSE_BUILDER =
			ThreadLocal.withInitial(() -> newBuilder(createParseFactory()));
	private static final ThreadLocal<Transformer> TRANSFORMER =
			ThreadLocal.withInitial(BrokerSygesikringClient::newTransformer);

	private final RestClient restClient;
	private final String apiKey;
	// wsa:To — Serviceplatformens SF0830-endpoint. Bruges KUN som addressing-header
	// (paritet med CXF's in-process-envelope); selve HTTP-kaldet går til broker'en.
	private final String wsaToAddress;
	private final JAXBContext jaxbContext;
	private final ObjectFactory objectFactory = new ObjectFactory();

	public BrokerSygesikringClient(RestClient restClient, String apiKey, String wsaToAddress) {
		this.restClient = restClient;
		this.apiKey = apiKey;
		this.wsaToAddress = wsaToAddress;
		try {
			this.jaxbContext = JAXBContext.newInstance(
					ObjectFactory.class,
					dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.callcontext.ObjectFactory.class,
					dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.invocationcontext.ObjectFactory.class);
		} catch (JAXBException e) {
			throw new IllegalStateException("Could not create JAXB context for SF0830 types", e);
		}
	}

	public static BrokerSygesikringClient create(Sygesikring config) {
		HttpClient httpClient = HttpClient.newBuilder()
				.connectTimeout(Duration.ofMillis(config.getConnectTimeoutMs()))
				.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(Duration.ofMillis(config.getReadTimeoutMs()));
		RestClient restClient = RestClient.builder()
				.requestFactory(requestFactory)
				.baseUrl(config.getBroker().getBaseUrl())
				.build();
		return new BrokerSygesikringClient(restClient, config.getBroker().getApiKey(), config.getEndpointUrl());
	}

	@Override
	public SygesikringsoplysningerLaesResponseType sygesikringsoplysningerLaes(SygesikringsoplysningerLaesRequestType request) throws ServiceplatformFault {
		String requestId = UUID.randomUUID().toString();
		byte[] envelope = buildEnvelope(request);

		RawResponse response = post(envelope, callerIdentifier(request), requestId);
		if (response.statusCode() < 200 || response.statusCode() >= 300) {
			// Broker-fejl (RFC 7807 problem+json): unauthenticated/bad-target/sts-failure m.fl.
			// — infrastruktur set fra SSRService, så de mappes til WebServiceException.
			throw new WebServiceException("SF0830 broker request failed (HTTP " + response.statusCode()
					+ ", requestId " + requestId + "): " + bodyExcerpt(response.body()));
		}
		return parseResponse(response.body(), requestId);
	}

	// --- request ---

	private byte[] buildEnvelope(SygesikringsoplysningerLaesRequestType request) {
		try {
			DocumentBuilder builder = ENVELOPE_BUILDER.get();
			builder.reset();
			Document doc = builder.newDocument();

			Element envelope = doc.createElementNS(SOAP11_NS, "soapenv:Envelope");
			doc.appendChild(envelope);

			Element header = doc.createElementNS(SOAP11_NS, "soapenv:Header");
			envelope.appendChild(header);
			appendWsAddressingHeaders(doc, header);

			Element body = doc.createElementNS(SOAP11_NS, "soapenv:Body");
			envelope.appendChild(body);
			jaxbContext.createMarshaller().marshal(objectFactory.createSygesikringsoplysningerLaesRequest(request), body);

			return serialize(doc);
		} catch (Exception e) {
			throw new WebServiceException("Could not build SF0830 SOAP envelope", e);
		}
	}

	private void appendWsAddressingHeaders(Document doc, Element header) {
		Element action = doc.createElementNS(WSA_NS, "wsa:Action");
		action.setTextContent(SOAP_ACTION);
		header.appendChild(action);

		Element messageId = doc.createElementNS(WSA_NS, "wsa:MessageID");
		messageId.setTextContent("urn:uuid:" + UUID.randomUUID());
		header.appendChild(messageId);

		Element to = doc.createElementNS(WSA_NS, "wsa:To");
		to.setTextContent(wsaToAddress);
		header.appendChild(to);

		Element replyTo = doc.createElementNS(WSA_NS, "wsa:ReplyTo");
		Element address = doc.createElementNS(WSA_NS, "wsa:Address");
		address.setTextContent(WSA_ANONYMOUS);
		replyTo.appendChild(address);
		header.appendChild(replyTo);
	}

	private static byte[] serialize(Document doc) throws Exception {
		Transformer transformer = TRANSFORMER.get();
		transformer.reset();
		transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		transformer.transform(new DOMSource(doc), new StreamResult(out));
		return out.toByteArray();
	}

	private String callerIdentifier(SygesikringsoplysningerLaesRequestType request) {
		if (request.getCallContext() == null) {
			return null;
		}
		return request.getCallContext().getOnBehalfOfUser();
	}

	private RawResponse post(byte[] envelope, String callerIdentifier, String requestId) {
		try {
			return restClient.post()
					.uri(FORWARD_PATH)
					.contentType(TEXT_XML_UTF8)
					.headers(headers -> {
						headers.set("SOAPAction", "\"" + SOAP_ACTION + "\"");
						headers.set(HEADER_API_KEY, apiKey);
						headers.set(HEADER_TARGET_SERVICE, TARGET_SERVICE);
						headers.set(HEADER_REQUEST_ID, requestId);
						if (callerIdentifier != null && !callerIdentifier.isBlank()) {
							headers.set(HEADER_CALLER_IDENTIFIER, callerIdentifier);
						}
					})
					.body(envelope)
					// 4xx/5xx håndteres af kalderen — broker'ens problem+json skal med i
					// fejlbeskeden, og en SOAP-fault kan i princippet ride på non-2xx.
					.exchange((req, res) -> {
						byte[] body = res.getBody().readNBytes(MAX_RESPONSE_BYTES);
						if (res.getBody().read() != -1) {
							throw new WebServiceException("SF0830 broker response exceeds " + MAX_RESPONSE_BYTES
									+ " bytes (requestId " + requestId + ") — refusing to read further");
						}
						return new RawResponse(res.getStatusCode().value(), body);
					});
		} catch (ResourceAccessException e) {
			throw new WebServiceException("SF0830 broker unreachable (requestId " + requestId + ")", e);
		}
	}

	// --- response ---

	private SygesikringsoplysningerLaesResponseType parseResponse(byte[] body, String requestId) throws ServiceplatformFault {
		Element bodyElement;
		try {
			Document doc = parseSecure(body);
			bodyElement = firstChildElement(doc.getDocumentElement(), "Body");
		} catch (Exception e) {
			throw new WebServiceException("Could not parse SF0830 response (requestId " + requestId + ")", e);
		}
		if (bodyElement == null) {
			throw new WebServiceException("SF0830 response has no SOAP body (requestId " + requestId + ")");
		}

		Element payload = firstChildElement(bodyElement, null);
		if (payload == null) {
			throw new WebServiceException("SF0830 response SOAP body is empty (requestId " + requestId + ")");
		}

		// En forretnings-SOAP-fault fra Serviceplatformen kommer som HTTP 200 med
		// faulten i body (pass-through fra broker'en) — afgøres her, ikke på status.
		if ("Fault".equals(payload.getLocalName())) {
			throwFaultException(payload, requestId);
		}

		try {
			return jaxbContext.createUnmarshaller()
					.unmarshal(payload, SygesikringsoplysningerLaesResponseType.class)
					.getValue();
		} catch (JAXBException e) {
			throw new WebServiceException("Could not unmarshal SF0830 response payload <" + payload.getLocalName()
					+ "> (requestId " + requestId + ")", e);
		}
	}

	// ServiceplatformFault-detail → den checked fault SSRService allerede håndterer;
	// alle andre faults → WebServiceException med fault-teksten (afgørende for fejlsøgning).
	private void throwFaultException(Element fault, String requestId) throws ServiceplatformFault {
		String faultText = extractFaultText(fault);
		NodeList details = fault.getElementsByTagNameNS(FAULT_NS, "ServiceplatformFault");
		if (details.getLength() > 0) {
			try {
				ServiceplatformFaultType faultInfo = jaxbContext.createUnmarshaller()
						.unmarshal(details.item(0), ServiceplatformFaultType.class)
						.getValue();
				throw new ServiceplatformFault(faultText, faultInfo);
			} catch (JAXBException e) {
				// Bevidst fallthrough: kan detail'en ikke unmarshalles, behandles faulten som
				// generisk (WebServiceException) frem for at miste fault-teksten helt. SSRService
				// logger og returnerer empty i begge tilfælde — kun log-kategorien afviger.
				log.warn("SF0830: could not unmarshal ServiceplatformFault detail (requestId {})", requestId, e);
			}
		}
		throw new WebServiceException("SOAP fault from SF0830 (requestId " + requestId + "): " + faultText);
	}

	private static String extractFaultText(Element fault) {
		// SOAP 1.1: <faultstring>; SOAP 1.2: <soap:Reason><soap:Text>
		NodeList faultString = fault.getElementsByTagName("faultstring");
		if (faultString.getLength() > 0) {
			return faultString.item(0).getTextContent();
		}
		NodeList reasonText = fault.getElementsByTagNameNS(SOAP12_NS, "Text");
		if (reasonText.getLength() > 0) {
			return reasonText.item(0).getTextContent();
		}
		return "(no fault text)";
	}

	private static Document parseSecure(byte[] body) throws Exception {
		DocumentBuilder builder = PARSE_BUILDER.get();
		builder.reset();
		return builder.parse(new ByteArrayInputStream(body));
	}

	private static DocumentBuilder newBuilder(DocumentBuilderFactory factory) {
		try {
			return factory.newDocumentBuilder();
		} catch (javax.xml.parsers.ParserConfigurationException e) {
			throw new IllegalStateException("Could not create XML document builder", e);
		}
	}

	private static Transformer newTransformer() {
		try {
			return createTransformerFactory().newTransformer();
		} catch (javax.xml.transform.TransformerConfigurationException e) {
			throw new IllegalStateException("Could not create XML transformer", e);
		}
	}

	private static DocumentBuilderFactory createEnvelopeFactory() {
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setNamespaceAware(true);
		return factory;
	}

	private static DocumentBuilderFactory createParseFactory() {
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setNamespaceAware(true);
		// XXE-hærdning: svaret kommer fra eksterne systemer.
		try {
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
			factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
		} catch (javax.xml.parsers.ParserConfigurationException e) {
			throw new IllegalStateException("XML parser does not support XXE hardening features", e);
		}
		factory.setXIncludeAware(false);
		factory.setExpandEntityReferences(false);
		return factory;
	}

	private static TransformerFactory createTransformerFactory() {
		TransformerFactory factory = TransformerFactory.newInstance();
		try {
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		} catch (javax.xml.transform.TransformerConfigurationException e) {
			throw new IllegalStateException("Transformer does not support secure processing", e);
		}
		return factory;
	}

	// Finder første child-ELEMENT, evt. filtreret på localName. Matcher både
	// SOAP 1.1- og 1.2-namespaces ved kun at se på localName — svaret passerer
	// broker'en urørt, så vi låser os ikke til én version.
	private static Element firstChildElement(Element parent, String localName) {
		NodeList children = parent.getChildNodes();
		for (int i = 0; i < children.getLength(); i++) {
			Node child = children.item(i);
			if (child instanceof Element element) {
				if (localName == null || localName.equals(element.getLocalName())) {
					return element;
				}
			}
		}
		return null;
	}

	private static String bodyExcerpt(byte[] body) {
		String text = new String(body, StandardCharsets.UTF_8);
		if (text.length() > 500) {
			return text.substring(0, 500) + "…";
		}
		return text;
	}

	private record RawResponse(int statusCode, byte[] body) {
	}
}
