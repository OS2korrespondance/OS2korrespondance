package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.ResourceResolver;
import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.config.JaxbConfiguration;
import dk.digitalidentity.medcommailbox.dao.BinaryDao;
import dk.digitalidentity.medcommailbox.dao.InboxDao;
import dk.digitalidentity.medcommailbox.dao.MailDao;
import dk.digitalidentity.medcommailbox.datatables.MailDatatableDao;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MailPayload;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import dk.digitalidentity.medcommailbox.model.entity.enums.CareCommunicationCategory;
import dk.digitalidentity.medcommailbox.model.entity.enums.EpisodeOfCareStatusCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReferenceType;
import dk.digitalidentity.medcommailbox.mapper.EmessageMapper;
import dk.digitalidentity.medcommailbox.service.dafolo.ArchiveBinaryService;
import dk.digitalidentity.medcommailbox.service.dafolo.ArchiveXmlService;
import dk.digitalidentity.medcommailbox.service.dafolo.ArchiveZipBuilder;
import dk.digitalidentity.medcommailbox.service.dafolo.FilarkivXmlSerializer;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.thymeleaf.ThymeleafAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.xml.sax.SAXException;

import java.time.LocalDateTime;

import javax.xml.XMLConstants;
import javax.xml.validation.SchemaFactory;

import static org.xmlunit.assertj.XmlAssert.assertThat;


@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(classes = { MailService.class, MailViewService.class, MailThreadService.class, BinaryService.class, EmessageMapper.class, JaxbConfiguration.class})
@ImportAutoConfiguration(ThymeleafAutoConfiguration.class)
@EnableConfigurationProperties(value = MedcomMailboxConfiguration.class)
public class MailServiceTest {
    @Autowired
    private MailService mailService;
    @Autowired
    private EmessageMapper emessageMapper;
    @MockitoBean
    private MedcomLogService logServiceMock;
	@MockitoBean
    private MailDao mailDaoMock;
	@MockitoBean
	private InboxDao inboxDaoMock;
	@MockitoBean
    private MailDatatableDao mailDatatableDaoMock;
	@MockitoBean
    private S3Service s3ServiceMock;
	@MockitoBean
    private RecipientService recipientServiceMock;
	@MockitoBean
    private FailedS3KeyService failedS3KeyService;
	@MockitoBean
    private BinaryDao binaryDao;
	@MockitoBean
	private ArchiveXmlService archiveXmlServiceMock;
	@MockitoBean
	private FilarkivXmlSerializer filarkivXmlSerializerMock;
	@MockitoBean
	private ArchiveBinaryService archiveBinaryServiceMock;
	@MockitoBean
	private ArchiveZipBuilder archiveZipBuilderMock;

    /**
     * This test will simply check that the Mail to Xml conversion works and is schema valid
     */
    @Test
    public void mailMessageValidates() throws SAXException {
        // Given
        final var mail = mockMail();
        final var schemaFactory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
        schemaFactory.setResourceResolver(new ResourceResolver("xsd/2006/07/01/"));
        final var xsdURL = this.getClass().getResource("/xsd/2006/07/01/EMessage.xsd");
        final var schema = schemaFactory.newSchema(xsdURL);

        // When
        final var msg = emessageMapper.fromMailToEmessage(mail, createSender());
        final var result = emessageMapper.toXML(msg);

        // Then
        assertThat(result.xml()).isValidAgainst(schema);
    }

    @Test
    public void arkivPdfListerBilag() {
        final var mail = mockMail();
        mail.setOriginalFolder(Folder.SENT);
        final var bilag = new Reference();
        bilag.setReferenceType(ReferenceType.BIN);
        bilag.setFilename("Bilag.pdf");
        mail.getReferences().add(bilag);

        Assertions.assertThat(mailService.getPdfHtml(mail)).contains("Bilag.pdf");
    }

    @Test
    public void pdfViserModtagetSamtaleSomWebvisningen() throws Exception {
        // Given — teksten er HTML, og <br> uden skråstreg er ikke gyldig XML
        final var mail = modtagetSamtale(
                "særlige &lt;tegn&gt; &amp; certificering \u22123<br>næste linje<p style=\"text-align: right;\">Til højre</p>",
                "Et ældre afsnit");

        // When
        final String html = mailService.getPdfHtml(mail);
        final byte[] pdf = mailService.convertHtmlToPdf(html);

        // Then
        Assertions.assertThat(new PdfTextExtractor(new PdfReader(pdf)).getTextFromPage(1))
                .contains("særlige <tegn> & certificering -3")
                .contains("Et ældre afsnit");
        Assertions.assertThat(html).contains("<p class=\"hoejre\">Til højre</p>");
    }

    @Test
    public void pdfHenterIkkeAdresserFraBeskedteksten() {
        final var mail = modtagetSamtale(
                "<p style=\"background-image:url(http://127.0.0.1:1/b.png)\">tekst</p>",
                "<img src=\"http://127.0.0.1:1/a.png\">ældre");

        Assertions.assertThat(mailService.getPdfHtml(mail)).doesNotContain("127.0.0.1");
    }

    @Test
    public void dybtIndlejretTekstBliverTilPdf() throws Exception {
        final var mail = mockMail();
        mail.setOriginalFolder(Folder.SENT);
        mail.setContent("<b>".repeat(5000) + "dybt");

        final byte[] pdf = mailService.convertHtmlToPdf(mailService.getPdfHtml(mail));

        Assertions.assertThat(new PdfTextExtractor(new PdfReader(pdf)).getTextFromPage(1)).contains("dybt");
    }

    private static Mail modtagetSamtale(String egenTekst, String aeldreTekst) {
        final var mail = mockMail();
        mail.setOriginalFolder(Folder.INBOX);
        mail.setCategory(CareCommunicationCategory.NURSING);
        mail.setSender(createRecipient());
        mail.setContent(egenTekst);
        mail.getPayloads().add(afsnit(mail, aeldreTekst, LocalDateTime.of(2026, 11, 30, 9, 0)));
        mail.getPayloads().add(afsnit(mail, egenTekst, LocalDateTime.of(2026, 12, 1, 11, 0)));
        return mail;
    }

    private static MailPayload afsnit(Mail mail, String tekst, LocalDateTime tid) {
        final var afsnit = new MailPayload();
        afsnit.setMail(mail);
        afsnit.setContent(tekst);
        afsnit.setSentAt(tid);
        return afsnit;
    }

    private static Mail mockMail() {
        final var mail = new Mail();
        mail.setSubject("Et emne");
        mail.setContent("Lorem ipsum dolor sit amet, consectetur adipiscing elit. Suspendisse nec pharetra sapien. Sed imperdiet, odio id dictum consectetur, elit massa viverra tortor, ut mattis est ex non velit. Sed faucibus et velit efficitur lobortis. Praesent nec viverra ante. Nulla consectetur nisi sollicitudin arcu ultrices commodo. Nam viverra sapien sit amet lacus aliquam, eget tristique elit interdum. Sed a sagittis nisi. Cras vel libero imperdiet, blandit nisi et, ullamcorper lectus. Morbi consequat elementum felis, eget tempor ante pretium id. Duis convallis, felis ut lacinia bibendum, erat sapien bibendum erat, eget interdum elit mauris nec diam.");
        mail.setRecipient(createRecipient());
        mail.setPatient(createPatient());
        return mail;
    }

    private static Patient createPatient() {
        final var patient = new Patient();
        patient.setCpr("1111111118");
        patient.setName("Et patient navn");
        patient.setAlternativeIdentifier(false);
        patient.setEpisodeOfCareStatusCode(EpisodeOfCareStatusCode.inaktiv);
        patient.setPostCodeIdentifier("8000");
        patient.setDistrictName("Århus C");
        patient.setStreetName("Gunnar Clausens vej");
        return patient;
    }

    private static Sender createSender() {
        final var sender = new Sender();
        sender.setEanIdentifier("123456789");
        sender.setIdentifierCode(IdentifierCode.lokationsnummer);
        sender.setIdentifier("123456789");
        sender.setOrganisationName("En afsender");
        return sender;
    }

    private static Recipient createRecipient() {
        final var recipient = new Recipient();
        recipient.setEanIdentifier("222222222");
        recipient.setIdentifierCode(IdentifierCode.lokationsnummer);
        recipient.setIdentifier("22222222");
        recipient.setShortOrganisationName("En modtager");
        recipient.setFullOrganisationName("En modtager");
        return recipient;
    }

}
