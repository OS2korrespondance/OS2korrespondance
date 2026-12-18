package dk.digitalidentity.medcommailbox.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.lowagie.text.DocumentException;
import dk.digitalidentity.medcommailbox.dao.InboxDao;
import dk.digitalidentity.medcommailbox.model.entity.Inbox;
import dk.digitalidentity.medcommailbox.model.entity.InboxFolder;
import dk.digitalidentity.medcommailbox.security.SecurityUtil;
import dk.digitalidentity.medcommailbox.service.dafolo.ArchiveBinaryService;
import dk.digitalidentity.medcommailbox.service.dafolo.ArchiveXmlService;
import dk.digitalidentity.medcommailbox.service.dafolo.ArchiveZipBuilder;
import dk.digitalidentity.medcommailbox.service.dafolo.FilarkivXmlSerializer;
import dk.digitalidentity.medcommailbox.service.dafolo.model.BinaryData;
import dk.digitalidentity.medcommailbox.service.dafolo.model.Filarkiv;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.dao.MailDao;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MailPayload;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.datatables.MailDatatableDao;
import dk.digitalidentity.medcommailbox.datatables.model.MailboxDatatableDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.jpa.datatables.mapping.DataTablesInput;
import org.springframework.data.jpa.datatables.mapping.DataTablesOutput;
import org.springframework.web.server.ResponseStatusException;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.xhtmlrenderer.pdf.ITextRenderer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.select.NodeTraversor;
import org.jsoup.safety.Safelist;
import org.jsoup.helper.W3CDom;

import static org.springframework.data.jpa.domain.Specification.where;

@Service
@Slf4j
public class MailService {
	@Autowired
	private InboxDao inboxDao;

	@Autowired
	private MailDao mailDao;

	@Autowired
	private S3Service s3Service;

	@Autowired
	private MedcomMailboxConfiguration config;

	@Autowired
	private TemplateEngine templateEngine;

	@Autowired
	private MailDatatableDao mailDatatableDao;

	@Autowired
	private ArchiveXmlService archiveXmlService;

	@Autowired
	private FilarkivXmlSerializer filarkivXmlSerializer;

	@Autowired
	private ArchiveBinaryService archiveBinaryService;

	@Autowired
	private ArchiveZipBuilder archiveZipBuilder;

	@Autowired
	private BinaryService binaryService;

	@Autowired
	private MailViewService mailViewService;

	private static final Safelist PDF_TEKST = Safelist.none().addTags("br", "p", "pre", "strong", "b", "em", "i", "u").addAttributes("p", "class");
	private static final int PDF_MAX_DYBDE = 100;

	private static final Pattern INVALID_XML_CHARS =
			Pattern.compile("[^\t\n\r\u0020-\uD7FF\uE000-\uFFFD]+");


	/**
	 * Checks if the current user is constrained from seeing the mail.
	 *
	 * @throws ResponseStatusException if access is not allowed
	 */
	public void hasAccess(Mail mail) {
		Set<String> constraints = SecurityUtil.getLocationNumberConstraint(config.getLocationNumberConstraintName(), config);
		if (!constraints.isEmpty() && constraints.stream().noneMatch(c -> mail.getAssociatedIdentifier().contains(c))) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		}
	}

	public record UnreadInInboxDTO(long unread, String name) {}
	
	public HashMap<String, UnreadInInboxDTO> getConstraints() {
		final Set<String> constraints = SecurityUtil.getLocationNumberConstraint(config.getLocationNumberConstraintName(), config);

		final HashMap<String, UnreadInInboxDTO> result = new HashMap<>();
		for (String constraint : constraints) {
			Sender sender = config.getSenders().stream().filter(s -> s.getEanIdentifier().equals(constraint)).findAny().orElse(null);
			if (sender == null) {
				log.warn("No sender configured for identifier: {}", constraint);
				result.put(constraint, new UnreadInInboxDTO(0, "⚠ Lokationsnummer " + constraint + " mangler konfiguration"));
				continue;
			}

			long unread = getUnreadForRootFolder(Folder.INBOX, Set.of(constraint));
			result.put(constraint, new UnreadInInboxDTO(unread, sender.getOrganisationName()));
		}
		
		return result;
	}

	public Optional<String> getSenderName(String constraint) {
		if (constraint == null || constraint.trim().isEmpty()) {
			log.debug("getSenderName called with null or empty constraint");
			return Optional.empty();
		}

		try {
			final Set<String> allowedConstraints = SecurityUtil.getLocationNumberConstraint(config.getLocationNumberConstraintName(), config);
			
			if (!allowedConstraints.contains(constraint)) {
				log.debug("Constraint '{}' not found.", constraint);
				return Optional.empty();
			}

			return config.getSenders().stream()
				.filter(sender -> constraint.equals(sender.getEanIdentifier()))
				.map(Sender::getOrganisationName)
				.filter(Objects::nonNull)
				.findFirst();
				
		} catch (Exception e) {
			log.warn("Error retrieving sender name for constraint '{}': {}", constraint, e.getMessage(), e);
			return Optional.empty();
		}
	}

	public long getTotalUnread() {
		Set<String> constraints = SecurityUtil.getLocationNumberConstraint(config.getLocationNumberConstraintName(), config);

		if (constraints == null) {
			throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "No location number constraints found");
		}

		return getUnreadForRootFolder(Folder.INBOX, constraints);
	}

	public List<Mail> getByFolder(Folder folder) {
		return mailDao.findByFolderAndDraftFalseOrderByReceivedDesc(folder);
	}

	public DataTablesOutput<MailboxDatatableDTO> getByFolderAndConstraints(DataTablesInput datatableInput, Folder folder, String[] constraints) {
		return mailDatatableDao.findAll(datatableInput,
				where(MailDatatableDao.inFolder(folder)
						.and(where(MailDatatableDao.withConstraints(constraints)))));
	}

	public DataTablesOutput<MailboxDatatableDTO> getByFolder(DataTablesInput datatableInput, Folder folder, Long inboxFolderId) {
		return mailDatatableDao.findAll(datatableInput,
				where(MailDatatableDao.inFolder(folder)
						.and(where(MailDatatableDao.withInboxFolderId(inboxFolderId)))));
	}

	public DataTablesOutput<MailboxDatatableDTO> getByFolder(DataTablesInput datatableInput, Folder folder) {
		return mailDatatableDao.findAll(datatableInput,
				where(MailDatatableDao.inFolder(folder))
						.and(MailDatatableDao.inboxFolderNull()));
	}

	public long getUnreadForRootFolder(final Folder folder, final Set<String> constrainedLocationNumbers) {
		if (constrainedLocationNumbers == null || constrainedLocationNumbers.isEmpty()) {
			return mailDao.countUnreadForRootFolder(folder);
		} else {
			return mailDao.countUnreadForRootFolder(folder, constrainedLocationNumbers);
		}
	}

	public long getCountByFolderAndNotDraft(final Folder folder, final InboxFolder inboxFolder, final Set<String> constrainedLocationNumbers) {
		if (constrainedLocationNumbers == null || constrainedLocationNumbers.isEmpty()) {
			if (inboxFolder != null) {
				return mailDao.countByFolderAndInboxFolderAndDraftFalse(folder, inboxFolder);
			} else {
				return mailDao.countByFolderAndDraftFalseAndInboxFolderNull(folder);
			}
		} else {
			if (inboxFolder != null) {
				return mailDao.countByFolderAndInboxFolderAndDraftFalse(folder, inboxFolder, constrainedLocationNumbers);
			} else {
				return mailDao.countByFolderAndDraftFalseAndInboxFolderNull(folder, constrainedLocationNumbers);
			}
		}
	}

	public long getCountByFolderAndReceivedNegativeReceiptAndReadFalse(final Folder folder, final Set<String> constrainedLocationNumbers) {
		if (constrainedLocationNumbers == null || constrainedLocationNumbers.isEmpty()) {
			return mailDao.countByFolderAndDraftFalseAndReceivedNegativeReceiptTrueAndReadFalse(folder);
		} else {
			return mailDao.countByFolderAndDraftFalseAndReceivedNegativeReceiptTrueAndReadFalse(folder, constrainedLocationNumbers);
		}
	}

	public Mail getById(long id) {
		return mailDao.findById(id);
	}

	public Mail getByIdForUpdate(long id) {
		return mailDao.findByIdForUpdate(id);
	}

	public Mail save(Mail mail) {
		return mailDao.save(mail);
	}

	public List<Mail> findByOriginalFolderAndDraftFalseAndS3FileKeyNotNull(final Folder folder) {
		return mailDao.findByOriginalFolderAndDraftFalseAndS3FileKeyNotNull(folder);
	}

	public Mail findIncomingByEnvelopeIdentifierAndLetterIdentifier(String envelopeIdentifier, String letterIdentifier, boolean incoming) {
		return mailDao.findByEnvelopeIdentifierAndLetterIdentifierAndIncoming(envelopeIdentifier, letterIdentifier, incoming);
	}

	@Transactional
	public void cleanUp() {
		long count = mailDao.deleteByDraftTrueAndCreatedBefore(LocalDateTime.now().minusDays(1));
		log.info("Deleted {} old mail drafts", count);
	}

	@Transactional
	public void deleteMails() {
		List<Mail> mailsToDelete = mailDao.findByDeletedDateBeforeAndFolder(LocalDate.now().minusDays(config.getDaysBeforeDeletion()), Folder.DELETED);
		for (Mail mail : mailsToDelete) {
			if (mail.getS3FileKey() != null) {
				s3Service.delete(mail.getS3FileKey());
			}
		}
		int count = mailsToDelete.size();
		mailDao.deleteAll(mailsToDelete);
		log.info("Deleted {} mails from deleted folder", count);
	}

	public void toArchive(Mail mail, String name, byte[] xml) {
		if (!config.isCreateArchives()) {
			log.info("Not creating archive, feature disabled");
			return;
		}
		try {
			String html = getPdfHtml(mail);
			byte[] pdf = convertHtmlToPdf(html);

			if (config.isOldArchiveStrategy()) {
				// Old strategy: upload PDF and XML separately
				s3Service.upload(config.getS3().getArchiveDirectory(), name + ".pdf", pdf);
				s3Service.upload(config.getS3().getArchiveDirectory(), name + ".xml", xml);
			}
			else {
				// New strategy: upload ZIP and XML
				createAndUploadZipArchive(mail, name, pdf);
				s3Service.upload(config.getS3().getArchiveDirectory(), name + ".xml", xml);
			}

		} catch (Exception e) {
			log.error("Could not upload copy to archive for mail with id {}", mail.getId(), e);
		}
	}

	private void createAndUploadZipArchive(Mail mail, String name, byte[] pdf) {
		try {
			// Build index.xml structure
			String pdfFileName = name + ".pdf";
			Filarkiv filarkiv = archiveXmlService.buildFilarkiv(mail, pdfFileName);
			byte[] indexXml = filarkivXmlSerializer.toXmlBytes(filarkiv);

			// Fetch binaries from S3
			BinaryData binaryData = archiveBinaryService.fetchBinariesFromS3(mail);

			// Build ZIP file
			byte[] zipFile = archiveZipBuilder.buildArchiveZip(
					indexXml,
					pdfFileName,
					pdf,
					binaryData.getAttachments(),
					binaryData.getAttachmentFileNames()
			);

			// TEMPORARY: Save locally for testing
			//saveZipLocally(zipFile, name);

			// Upload ZIP to S3
			s3Service.upload(config.getS3().getArchiveDirectory(), name + ".zip", zipFile);

			log.info("Successfully created ZIP archive for mail {} with {} attachments",
					mail.getId(), binaryData.getAttachments().size());

		} catch (Exception e) {
			log.error("Could not create ZIP archive for mail with id {}", mail.getId(), e);
		}
	}

	/**
	 * TEMPORARY: Save ZIP file locally for testing
	 */
	private void saveZipLocally(byte[] zipFile, String name) {
		try {
			java.nio.file.Path outputPath = java.nio.file.Paths.get(
					System.getProperty("user.home"),
					"medcom-archives",
					name + ".zip"
			);
			java.nio.file.Files.createDirectories(outputPath.getParent());
			java.nio.file.Files.write(outputPath, zipFile);
			log.info("Saved ZIP locally to: {}", outputPath.toAbsolutePath());
		} catch (Exception e) {
			log.error("Could not save ZIP locally", e);
		}
	}

	public String getPdfHtml(Mail mail) {
		var context = new Context();
		Map<String, Object> attributes = mailViewService.attributes(mail);
		context.setVariables(attributes);
		context.setVariable("content", pdfTekst((String) attributes.get("content")));
		Map<MailPayload, String> segmentTekst = new HashMap<>();
		Stream.of("threadSegments", "conversation")
				.flatMap(name -> ((List<?>) attributes.get(name)).stream())
				.map(MailPayload.class::cast)
				.forEach(payload -> segmentTekst.put(payload, pdfTekst(payload.getContent())));
		context.setVariable("segmentTekst", segmentTekst);
		// En ren Context kan ikke slå @binaryService op som webvisningen gør
		context.setVariable("binaryService", binaryService);
		return templateEngine.process("pdf/mail_pdf", context);
	}

	/** Beskedtekst er HTML fra afsenderen; PDF-motoren henter selv billeder og style-URL'er, så den får kun formateringen. */
	private static String pdfTekst(String html) {
		if (html == null) {
			return "";
		}
		Document tekst = Jsoup.parseBodyFragment(html);
		List<Element> forDybe = new ArrayList<>();
		NodeTraversor.traverse((node, dybde) -> {
			if (!(node instanceof Element element)) {
				return;
			}
			if (dybde > PDF_MAX_DYBDE) {
				forDybe.add(element);
			}
			else if ("p".equals(element.normalName())) {
				// OIOXML's højre- og centreret tekst kommer som style, som renses væk; klassen bærer justeringen.
				String style = element.attr("style");
				element.removeAttr("class");
				if (style.contains("text-align: right")) {
					element.attr("class", "hoejre");
				}
				else if (style.contains("text-align: center")) {
					element.attr("class", "midte");
				}
			}
		}, tekst.body());
		// Jsoups rensning og Flying Saucers opsætning går rekursivt i dybden, så dyb indlejring koster minutter eller stakken.
		forDybe.forEach(Element::unwrap);
		Document ren = new Cleaner(PDF_TEKST).clean(tekst);
		ren.outputSettings().prettyPrint(false);
		return ren.body().html();
	}

	public byte[] convertHtmlToPdf(String html) throws DocumentException, IOException {
		var outputStream = new ByteArrayOutputStream();
		var renderer = new ITextRenderer();
		// Den indbyggede Helvetica har ikke disse tegn, og uden erstatning forsvinder de fra PDF'en.
		String tegn = html.replace('\u2010', '-').replace('\u2011', '-').replace('\u2212', '-')
				.replace('\u202F', ' ').replace('\u2007', ' ');
		// Beskedteksten er HTML som i webvisningen, og den er ikke nødvendigvis gyldig XML, som Flying Saucer kræver.
		renderer.setDocument(W3CDom.convert(Jsoup.parse(INVALID_XML_CHARS.matcher(tegn).replaceAll(""))), null);
		renderer.layout();
		renderer.createPDF(outputStream);
		var result = outputStream.toByteArray();
		outputStream.close();
		return result;
	}

	@Transactional
	public void autoDelete() {
		for (Inbox inbox : inboxDao.findAll()) {
			if (!inbox.isAutoDeleteEnabled()) {
				continue;
			}

			LocalDateTime cutoff = LocalDateTime.now().minusDays(inbox.getAutoDeleteDays());
			int count = mailDao.autoDelete(Folder.DELETED, LocalDate.now(), inbox.getEanIdentifier(), cutoff);

			if (count > 0) {
				log.info("Auto-deleted {} mails from inbox {} (EAN: {})",
						count, inbox.getId(), inbox.getEanIdentifier());
			}
		}
	}
}
