package dk.digitalidentity.medcommailbox.controller.mvc;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Inbox;
import dk.digitalidentity.medcommailbox.model.entity.InboxFolder;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.UserProfile;
import dk.digitalidentity.medcommailbox.model.entity.enums.CareCommunicationCategory;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import dk.digitalidentity.medcommailbox.model.entity.enums.PractitionerRoleCode;
import dk.digitalidentity.medcommailbox.model.entity.enums.Status;
import dk.digitalidentity.medcommailbox.security.RequireSendAccess;
import dk.digitalidentity.medcommailbox.security.RequireUserAccess;
import dk.digitalidentity.medcommailbox.security.SecurityUtil;
import dk.digitalidentity.medcommailbox.service.InboxFolderService;
import dk.digitalidentity.medcommailbox.service.InboxSubscriberService;
import dk.digitalidentity.medcommailbox.service.MailService;
import dk.digitalidentity.medcommailbox.service.MailThreadService;
import dk.digitalidentity.medcommailbox.service.MailViewService;
import dk.digitalidentity.medcommailbox.service.MessageTemplateService;
import dk.digitalidentity.medcommailbox.service.RecipientService;
import dk.digitalidentity.medcommailbox.service.S3Service;
import dk.digitalidentity.medcommailbox.service.UserProfileService;
import dk.digitalidentity.medcommailbox.session.LandingInfo;
import dk.digitalidentity.medcommailbox.session.UserSession;
import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.Collator;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static dk.digitalidentity.medcommailbox.Constants.FOLDER_INBOX_ID;
import static dk.digitalidentity.medcommailbox.util.NullSafe.nullSafe;

@RequireUserAccess
@Controller
@Slf4j
public class MailController {
	private static final Collator DANSK = Collator.getInstance(Locale.forLanguageTag("da"));

	@Autowired
	private MailService mailService;

	@Autowired
	private MailThreadService mailThreadService;

	@Autowired
	private MailViewService mailViewService;

	@Autowired
	private RecipientService recipientService;

	@Autowired
	private MedcomMailboxConfiguration configuration;

	@Autowired
	private InboxFolderService inboxFolderService;

	@Autowired
	private UserSession userSession;

	@Autowired
	private MessageTemplateService messageTemplateService;
	@Autowired
	private S3Service s3Service;
	@Autowired
	private InboxSubscriberService inboxSubscriberService;

	@Autowired
	private UserProfileService userProfileService;

	@Autowired
	private SecurityUtil securityUtil;

	@GetMapping("/mailbox/{folder}")
	public String getMailbox(Model model, @PathVariable Folder folder, @RequestParam(name = "folder", required = false) Long inboxFolderId, HttpSession httpSession) {
		Set<String> constraints = SecurityUtil.getLocationNumberConstraint(configuration.getLocationNumberConstraintName(), configuration);

		InboxFolder inboxFolder = null;
		if (folder.equals(Folder.INBOX)) {
			if (inboxFolderId != null) {
				inboxFolder = inboxFolderService.findById(inboxFolderId);
			}
		}

		// When user just logged in and has no inbox selected
		String defaultInbox = (String) httpSession.getAttribute("selectedInbox");
		if (defaultInbox == null && !constraints.isEmpty()) {
			String firstConstraint = constraints.iterator().next();
			httpSession.setAttribute("selectedInbox", firstConstraint);
			defaultInbox = firstConstraint;
		}
		
		//limit mails to the selected inbox
		if (defaultInbox != null && !constraints.isEmpty()) {
			// remove all except selected constraint
			for (Iterator<String> iterator = constraints.iterator(); iterator.hasNext();) {
				String constraint = iterator.next();
				if (!constraint.equals(defaultInbox)) {
					iterator.remove();
				}
			}
		}

		model.addAttribute("inboxUnreadCount", mailService.getUnreadForRootFolder(Folder.INBOX, constraints));
		model.addAttribute("negativeReceiptCount", mailService.getCountByFolderAndReceivedNegativeReceiptAndReadFalse(Folder.SENT, constraints));
		model.addAttribute("folderCount", mailService.getCountByFolderAndNotDraft(folder, inboxFolder, constraints));
		model.addAttribute("folder", folder);
		model.addAttribute("inboxFolder", inboxFolder);
		model.addAttribute("inboxFolders", inboxFolderService.findAll());
		model.addAttribute("daysBeforeDeletion", configuration.getDaysBeforeDeletion());

		return "mailbox";
	}

	@GetMapping("/mail/{id}")
	public String getMail(Model model, @PathVariable long id) {
		final Set<String> constraints = SecurityUtil.getLocationNumberConstraint(configuration.getLocationNumberConstraintName(), configuration);
		Mail mail = mailService.getById(id);
		if (mail == null) {
			return "redirect:/mailbox/INBOX";
		}
		mailService.hasAccess(mail);
		if (!mail.isRead()) {
			mail.setRead(true);
			mail = mailService.save(mail);
		}

		model.addAttribute("inboxUnreadCount", mailService.getUnreadForRootFolder(Folder.INBOX, constraints));
		model.addAllAttributes(mailViewService.attributes(mail));
		model.addAttribute("daysBeforeDeletion", configuration.getDaysBeforeDeletion());
		model.addAttribute("inboxFolders", inboxFolderService.findAll());
		model.addAttribute("inboxFolderId", mail.getInboxFolder() == null ? FOLDER_INBOX_ID : mail.getInboxFolder().getId());
		model.addAttribute("fhirEnabled", configuration.isFhirEnabled());

		return "view_mail";
	}

	@GetMapping("/mail/{id}/answer")
	public String answer(Model model, @PathVariable long id) {
		Set<String> constraints = SecurityUtil.getLocationNumberConstraint(configuration.getLocationNumberConstraintName(), configuration);

		Mail mail = mailService.getById(id);
		if (mail == null) {
			return "redirect:/mailbox/INBOX";
		}

		if (configuration.isFhirEnabled() && !mail.isFhirMessage()) {
			return "redirect:/mail/" + id;
		}

		List<Sender> senders = configuration.getSenders().stream()
				.filter(s -> constraints.isEmpty() || constraints.contains(s.getEanIdentifier()))
				.sorted(Comparator.comparing(Sender::getOrganisationName, DANSK))
				.toList();

		Mail newMail = createDraftMail(mail);
		if (newMail.getRecipient() == null) {
			log.warn("Cannot reply to mail {}: originalFolder={}, recipient={}, sender={}", id,
					mail.getOriginalFolder(),
					mail.getRecipient() != null ? mail.getRecipient().getEanIdentifier() : null,
					mail.getSender() != null ? mail.getSender().getEanIdentifier() : null);
			return "redirect:/mail/" + id;
		}
		userSession.registerDraft(newMail.getId());

		record MessageTemplateNameOnlyDTO(long id, String name) {
		}
		final List<MessageTemplateNameOnlyDTO> messageTemplates = messageTemplateService.getAllSortedByName().stream()
				.map(template -> new MessageTemplateNameOnlyDTO(template.getId(), template.getTemplateName()))
				.toList();

		model.addAttribute("messageTemplates", messageTemplates);
		model.addAttribute("inboxUnreadCount", mailService.getUnreadForRootFolder(Folder.INBOX, constraints));
		model.addAttribute("negativeReceiptCount", mailService.getCountByFolderAndReceivedNegativeReceiptAndReadFalse(Folder.SENT, constraints));
		model.addAttribute("id", newMail.getId());
		model.addAttribute("answer", true);
		model.addAttribute("patient", newMail.getPatient());
		model.addAttribute("subject", mail.getSubject());
		model.addAttribute("to", newMail.getRecipient().getShortOrganisationName());
		model.addAttribute("recipientBlocksAttachments", newMail.getRecipient().attachmentsBlocked());
		model.addAttribute("specificSender", newMail.getSpecificSender());
		model.addAttribute("specificRecipient", newMail.getSpecificRecipient());

		model.addAttribute("senders", senders);

		String emailSignature = userProfileService.getSignature(securityUtil.getUserId());
		model.addAttribute("emailSignature", emailSignature);

		addFhirModelAttributes(model, securityUtil.getUserId(), mail.getCategory());

		return "compose_mail/compose_mail";
	}

	@GetMapping("/mail/{id}/forward")
	public String forward(Model model, @PathVariable long id) {
		Set<String> constraints = SecurityUtil.getLocationNumberConstraint(configuration.getLocationNumberConstraintName(), configuration);

		Mail mail = mailService.getById(id);
		if (mail == null) {
			return "redirect:/mailbox/INBOX";
		}

		if (configuration.isFhirEnabled() && !mail.isFhirMessage()) {
			return "redirect:/mail/" + id;
		}

		final List<Sender> senders = configuration.getSenders().stream()
				.filter(s -> constraints.contains(s.getEanIdentifier()))
				.sorted(Comparator.comparing(Sender::getOrganisationName, DANSK))
				.toList();

		//Set fields specific for a forwarded mail

		Mail newMail = new Mail();
		newMail.setDraft(true);
		if (configuration.isFhirEnabled()) {
			// FHIR forward: history lives in payloads, content starts empty
			newMail.setContent("");
			// Hele tråden videresendes altid, uanset hvilken besked i den man står på (Send 3.3.8.2).
			newMail.setForwardedFrom(mailThreadService.newestInThread(mail));
			// The subject becomes the CareCommunication's topic, which belongs to the thread. Marking
			// it "fw:" would rename the thread for everyone in it, and once per hop at that.
			newMail.setSubject(mail.getSubject());
		} else {
			newMail.setContent(buildForwardingHeader(mail.getReceived(), mail.getSender(), mail.getContent()));
			newMail.setSubject("fw: " + mail.getSubject());
		}
		newMail.setFolder(Folder.SENT);
		newMail.setOriginalFolder(Folder.SENT);
		newMail.setRead(true);
		newMail.setSender(mail.getRecipient());
		newMail.setStatus(Status.WAITING);
		newMail.setHighPriority(mail.isHighPriority());
		newMail.setRecipient(mail.getSender());
		newMail.setPatient(mail.getPatient());
		newMail.setAssociatedIdentifier(mail.getAssociatedIdentifier());

		mailService.save(newMail);
		userSession.registerDraft(newMail.getId());

		//Find content templates
		record MessageTemplateNameOnlyDTO(long id, String name) {
		}
		final List<MessageTemplateNameOnlyDTO> messageTemplates = messageTemplateService.getAllSortedByName().stream()
				.map(template -> new MessageTemplateNameOnlyDTO(template.getId(), template.getTemplateName()))
				.toList();

		model.addAttribute("messageTemplates", messageTemplates);
		model.addAttribute("inboxUnreadCount", mailService.getUnreadForRootFolder(Folder.INBOX, constraints));
		model.addAttribute("negativeReceiptCount", mailService.getCountByFolderAndReceivedNegativeReceiptAndReadFalse(Folder.SENT, constraints));
		model.addAttribute("id", newMail.getId());
		model.addAttribute("answer", false);
		model.addAttribute("forward", true);
		model.addAttribute("patient", newMail.getPatient());
		model.addAttribute("subject", newMail.getSubject());
		model.addAttribute("selectedSender", nullSafe(() -> senders.stream().filter(s -> userSession.getLandingInfo().getSenderEan().equals(s.getEanIdentifier())).findFirst().orElse(null), null));
		model.addAttribute("senders", senders);
		model.addAttribute("content", newMail.getContent());
		model.addAttribute("patientName", mail.getPatient().getName());
		model.addAttribute("patientCpr", mail.getPatient().getCpr());
		if (configuration.isFhirEnabled()) {
			// Afsnittene følger med beskeden uden at stå i tekstfeltet, så de vises for sig.
			model.addAttribute("forwardedSegments", mailThreadService.ownSegments(newMail.getForwardedFrom()));
			model.addAttribute("forwardHasFiles", mailThreadService.carriesFiles(newMail.getForwardedFrom()));
		}

		String emailSignature = userProfileService.getSignature(securityUtil.getUserId());
		model.addAttribute("emailSignature", emailSignature);

		addFhirModelAttributes(model, securityUtil.getUserId(), mail.getCategory());

		return "compose_mail/compose_mail";
	}

	public record MessageTemplateNameOnlyDTO(long id, String name) {
	}

	@RequireSendAccess
	@GetMapping("/mail/new")
	public String newMail(Model model, HttpSession httpSession) throws IOException {
		Set<String> constraints = SecurityUtil.getLocationNumberConstraint(configuration.getLocationNumberConstraintName(), configuration);

		Mail newMail = new Mail();
		newMail.setDraft(true);
		newMail.setContent("");
		newMail.setFolder(Folder.SENT);
		newMail.setOriginalFolder(Folder.SENT);
		newMail.setSubject("");
		newMail.setRead(true);

		newMail.setStatus(Status.WAITING);
		newMail = mailService.save(newMail);
		userSession.registerDraft(newMail.getId());

		final List<Sender> senders = configuration.getSenders().stream()
				.filter(s -> constraints.contains(s.getEanIdentifier()))
				.sorted(Comparator.comparing(Sender::getOrganisationName, DANSK))
				.toList();

		record MessageTemplateNameOnlyDTO(long id, String name) {
		}
		final List<MessageTemplateNameOnlyDTO> messageTemplates = messageTemplateService.getAllSortedByName().stream()
				.map(template -> new MessageTemplateNameOnlyDTO(template.getId(), template.getTemplateName()))
				.toList();
		String groupId = nullSafe(() -> userSession.getLandingInfo().getGroupId(), "");
		if (groupId != null && !groupId.isEmpty()) {
			final String postfix = s3Service.encrypting() ? ".zip.encrypted" : ".zip";
			final String s3Key = configuration.getS3().getBinDirectory() + "/" + groupId + postfix;

			byte[] zipBytes = s3Service.downloadFromS3(s3Key);

			if (zipBytes != null && zipBytes.length > 0) {
				try {
					List<Map<String, Object>> extractedFiles = unzipFiles(zipBytes);

					// Convert to base64 for frontend
					List<Map<String, Object>> fileData = new ArrayList<>();
					for (Map<String, Object> file : extractedFiles) {
						Map<String, Object> fileInfo = new HashMap<>();
						fileInfo.put("fileName", (String) file.get("fileName"));

						// Encode the content as base64
						byte[] fileContent = (byte[]) file.get("content");
						String base64Content = Base64.getEncoder().encodeToString(fileContent);
						fileInfo.put("content", base64Content);

						fileInfo.put("size", file.get("size"));
						fileData.add(fileInfo);
					}

					model.addAttribute("preloadedFiles", fileData);
					model.addAttribute("expiredFile", false);
				} catch (IOException e) {
					log.warn("Error extracting files from zip for groupId {}", groupId, e);
				}
			} else {
				model.addAttribute("expiredFile", true);
			}
		}
		Object selectedInbox = httpSession.getAttribute("selectedInbox");
		model.addAttribute("messageTemplates", messageTemplates);
		model.addAttribute("inboxUnreadCount", mailService.getUnreadForRootFolder(Folder.INBOX, constraints));
		model.addAttribute("negativeReceiptCount", mailService.getCountByFolderAndReceivedNegativeReceiptAndReadFalse(Folder.SENT, constraints));
		model.addAttribute("id", newMail.getId());
		model.addAttribute("answer", false);
		String landingRecipientEan = nullSafe(() -> userSession.getLandingInfo().getReceiverEan(), null);
		Recipient landingRecipient = recipientService.findByEanIdentifier(landingRecipientEan).filter(Recipient::isActive).orElse(null);
		if (landingRecipient == null && landingRecipientEan != null && !landingRecipientEan.isBlank()) {
			model.addAttribute("recipientHint", "Modtageren " + landingRecipientEan + " kan ikke modtage korrespondance");
		} else if (landingRecipient != null && landingRecipient.attachmentsBlocked() && model.containsAttribute("preloadedFiles")) {
			model.addAttribute("recipientHint", landingRecipient.getFullOrganisationName() + " kan ikke modtage bilag");
			landingRecipient = null;
		}
		model.addAttribute("selectedRecipient", landingRecipient);
		model.addAttribute("senders", senders);
		model.addAttribute("selectedSender", selectedInbox != null
				? senders.stream().filter(s -> selectedInbox.equals(s.getIdentifier())).findFirst().orElse(null)
				: nullSafe(() -> senders.stream().filter(s -> userSession.getLandingInfo().getSenderEan().equals(s.getEanIdentifier())).findFirst().orElse(null), null));

		model.addAttribute("patientName", nullSafe(() -> userSession.getLandingInfo().getPatientName(), ""));
		model.addAttribute("patientCpr", nullSafe(() -> userSession.getLandingInfo().getPatientCpr(), ""));
		model.addAttribute("subject", nullSafe(() -> userSession.getLandingInfo().getSubject(), ""));
		model.addAttribute("selectedStatus", nullSafe(() -> userSession.getLandingInfo().getEpisodeOfCareStatusCode(), null));
		model.addAttribute("caseId", nullSafe(() -> userSession.getLandingInfo().getCaseId(), null));
		userSession.setLandingInfo(LandingInfo.builder().build());

		// Load user's email signature
		String emailSignature = userProfileService.getSignature(securityUtil.getUserId());
		model.addAttribute("emailSignature", emailSignature);

		addFhirModelAttributes(model, securityUtil.getUserId());

		return "compose_mail/compose_mail";
	}

	private Mail createDraftMail(Mail mail) {
		Mail newMail = new Mail();
		newMail.setDraft(true);
		newMail.setContent("");
		newMail.setFolder(Folder.SENT);
		newMail.setOriginalFolder(Folder.SENT);
		// Svarer man på sin egen afsendte besked, går svaret til den man skrev til — ikke til
		// afsenderfeltet, som kun er udfyldt på beskeder vi har modtaget.
		newMail.setRecipient(mail.getOriginalFolder() == Folder.SENT ? mail.getRecipient() : mail.getSender());
		newMail.setSubject(mail.getSubject());
		newMail.setRead(true);
		//TODO sæt rigtig status, når vi ved hvad der skal bruges
		newMail.setStatus(Status.WAITING);
		// Svaret skal bære hele trådens historik med, så det peger på trådens nyeste besked —
		// ellers taber et svar afsendt fra en ældre besked de afsnit der er kommet siden.
		newMail.setAnswerTo(mailThreadService.newestInThread(mail));
		// Samme valg som mapperen træffer ud fra den besked der svares på.
		Mail previous = newMail.getAnswerTo();
		newMail.setSpecificRecipient(previous.getOriginalFolder() == Folder.SENT
				? previous.getSpecificRecipient()
				: previous.getSpecificSender());
		newMail.setSpecificSender(previous.getOriginalFolder() == Folder.SENT
				? previous.getSpecificSender()
				: previous.getSpecificRecipient());
		newMail.setPatient(mail.getPatient());
		newMail.setAssociatedIdentifier(mail.getAssociatedIdentifier());
		newMail.setConversationId(mail.getConversationId());
		return mailService.save(newMail);
	}

	private String buildForwardingHeader(LocalDateTime originalDate, Recipient originalSender, String originalContent) {
		String pattern = "dd/MM/yyyy HH:mm";
		DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern);
		String formattedDate = originalDate.format(formatter);
		return "- - - - - Videresendt besked - - - - -" + System.lineSeparator() +
				"Dato:\t" + formattedDate + System.lineSeparator() +
				"Fra: \t" + originalSender.getShortOrganisationName() + System.lineSeparator() +
				"- - - - - - - - - - - - - - - - - - - - - - - - - - -" + System.lineSeparator() +
				System.lineSeparator() +
				originalContent;
	}

	public List<Map<String, Object>> unzipFiles(byte[] zipBytes) throws IOException {
		List<Map<String, Object>> files = new ArrayList<>();

		try (ByteArrayInputStream bais = new ByteArrayInputStream(zipBytes);
				ZipInputStream zis = new ZipInputStream(bais)) {

			ZipEntry entry;
			while ((entry = zis.getNextEntry()) != null) {
				if (entry.isDirectory()) {
					continue;
				}

				ByteArrayOutputStream baos = new ByteArrayOutputStream();
				byte[] buffer = new byte[1024];
				int len;
				while ((len = zis.read(buffer)) > 0) {
					baos.write(buffer, 0, len);
				}

				Map<String, Object> file = new HashMap<>();
				file.put("fileName", entry.getName());
				file.put("content", baos.toByteArray());
				file.put("size", entry.getSize());
				files.add(file);

				zis.closeEntry();
			}
		}

		return files;
	}

	record InboxAutoReplyDTO(String eanIdentifier,
			String organisationName,
			boolean autoReplyEnabled,
			String autoReplySubject,
			String autoReplyMessage,
			LocalDate autoReplyStartDate,
			LocalDate autoReplyEndDate) {}

	@GetMapping("/mailbox/autoreply")
	public String getAutoReplySettings(Model model) {
		Set<String> constraints = SecurityUtil.getLocationNumberConstraint(configuration.getLocationNumberConstraintName(), configuration);
		List<InboxAutoReplyDTO> inboxes = configuration.getSenders().stream()
				.filter(s -> constraints.isEmpty() || constraints.contains(s.getEanIdentifier()))
				.map(s -> {
					final Inbox inbox = inboxSubscriberService.getOrCreateInbox(s.getEanIdentifier());
					return new InboxAutoReplyDTO(s.getEanIdentifier(), s.getOrganisationName(),
							inbox.isAutoReplyEnabled(), inbox.getAutoReplySubject(), inbox.getAutoReplyMessage(),
							inbox.getAutoReplyStartDate(), inbox.getAutoReplyEndDate());
				})
				.toList();
		model.addAttribute("inboxes", inboxes);
		model.addAttribute("autoReplyUrl", "/rest/mail/settings/setAutoReply");
		return "mailbox/autoreply";
	}

	private void addFhirModelAttributes(Model model, String userId) {
		addFhirModelAttributes(model, userId, null);
	}

	/** @param selectedCategory trådens kategori, så et svar eller en videresendelse arver den. */
	private void addFhirModelAttributes(Model model, String userId, CareCommunicationCategory selectedCategory) {
		model.addAttribute("fhirEnabled", configuration.isFhirEnabled());
		if (configuration.isFhirEnabled()) {
			// "Andet" står sidst, resten alfabetisk.
			model.addAttribute("categories", Arrays.stream(CareCommunicationCategory.values())
					.sorted(Comparator.comparing((CareCommunicationCategory c) -> c == CareCommunicationCategory.OTHER)
							.thenComparing(CareCommunicationCategory::getDisplayName, DANSK))
					.toList());
			model.addAttribute("selectedCategory", selectedCategory);
			model.addAttribute("practitionerRoles", PractitionerRoleCode.selectable());

			Optional<UserProfile> profile = userProfileService.getByUserId(userId);
			model.addAttribute("profileAuthorName", profile.map(UserProfile::getAuthorName).orElse(""));
			model.addAttribute("profileAuthorRole", profile.map(UserProfile::getAuthorRole).orElse(null));
			model.addAttribute("profileAuthorRoleText", profile.map(UserProfile::getAuthorRoleText).orElse(""));
			model.addAttribute("profileAuthorPhone", profile.map(UserProfile::getAuthorPhone).orElse(""));
		}
	}

}
