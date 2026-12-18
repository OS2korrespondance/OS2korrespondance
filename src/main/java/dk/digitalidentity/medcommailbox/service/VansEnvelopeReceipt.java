package dk.digitalidentity.medcommailbox.service;

import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

/** Transportkvittering i VANSEnvelope; operatøren afleverer dem uudpakket for de beskeder den selv har konverteret. */
record VansEnvelopeReceipt(boolean positive, String error, String sender) {

	static boolean isVansEnvelope(byte[] xml) {
		return new String(xml, 0, Math.min(xml.length, 1000), StandardCharsets.UTF_8)
				.contains("urn:oio:medcom:vans-envelope:");
	}

	static VansEnvelopeReceipt parse(byte[] xml) throws Exception {
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setNamespaceAware(true);
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		factory.setXIncludeAware(false);
		factory.setExpandEntityReferences(false);
		Document doc = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
		return new VansEnvelopeReceipt(text(doc, "PositiveMessage") != null, text(doc, "Description"), text(doc, "SenderID"));
	}

	private static String text(Document doc, String localName) {
		NodeList nodes = doc.getElementsByTagNameNS("*", localName);
		return nodes.getLength() == 0 ? null : nodes.item(0).getTextContent().trim();
	}
}
