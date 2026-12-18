package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.dao.MailDao;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MailPayload;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReferenceType;
import dk.digitalidentity.medcommailbox.model.entity.enums.Folder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Samler en tråd på tværs af de beskeder der deler communication identifier.
 * <p>
 * Hver modtaget besked bærer hele samtalen med, så det samme afsnit findes i flere beskeder.
 * Kopierne er ikke nødvendigvis tegnidentiske — MedComs egne eksempler flytter linjeskift og
 * forkorter signaturer — så afsnittets egen identifikator er det eneste der kan bære en dublet‑
 * kontrol. Afsnit uden identifikator vises som de er.
 */
@Service
@RequiredArgsConstructor
public class MailThreadService {
	private final MailDao mailDao;

	/**
	 * Trådens afsnit i kronologisk orden, hvert afsnit én gang.
	 * Er beskeden ikke en del af en tråd, er resultatet dens egne afsnit.
	 */
	@Transactional(readOnly = true)
	public List<MailPayload> segmentsFor(Mail mail) {
		if (mail.getConversationId() == null || mail.getAssociatedIdentifier() == null) {
			return sorted(new ArrayList<>(mail.getPayloads()));
		}
		List<Mail> thread = mailDao.findByConversationIdAndAssociatedIdentifierAndDraftFalseAndFolderNot(
				mail.getConversationId(), mail.getAssociatedIdentifier(), Folder.DELETED);
		if (thread.size() <= 1) {
			return sorted(new ArrayList<>(mail.getPayloads()));
		}

		List<MailPayload> withoutIdentifier = new ArrayList<>();
		Map<String, MailPayload> byIdentifier = new LinkedHashMap<>();
		for (Mail other : thread) {
			for (MailPayload payload : other.getPayloads()) {
				if (payload.getIdentifier() == null) {
					withoutIdentifier.add(payload);
					continue;
				}
				byIdentifier.merge(payload.getIdentifier(), payload, MailThreadService::preferred);
			}
		}

		List<MailPayload> segments = new ArrayList<>(byIdentifier.values());
		segments.addAll(withoutIdentifier);
		return sorted(segments);
	}

	/** Beskedens egne afsnit i rækkefølge — dem en videresendelse bærer med. */
	@Transactional(readOnly = true)
	public List<MailPayload> ownSegments(Mail mail) {
		return sorted(new ArrayList<>(mail.getPayloads()));
	}

	/** Om en videresendelse af beskeden bærer filer med; links tæller ikke. */
	@Transactional(readOnly = true)
	public boolean carriesFiles(Mail mail) {
		return mail.getPayloads().stream().anyMatch(p -> p.isAttachment() && p.getAttachmentUrl() == null);
	}

	/**
	 * Den besked et svar skal bygge videre på: trådens nyeste modtagne, så svaret bærer alle
	 * afsnit med. Uden tråd er det beskeden selv.
	 */
	@Transactional(readOnly = true)
	public Mail newestInThread(Mail mail) {
		if (mail.getConversationId() == null || mail.getAssociatedIdentifier() == null) {
			return mail;
		}
		return mailDao.findByConversationIdAndAssociatedIdentifierAndDraftFalseAndFolderNot(
						mail.getConversationId(), mail.getAssociatedIdentifier(), Folder.DELETED).stream()
				.max(Comparator.comparing(MailThreadService::whenItHappened, Comparator.nullsFirst(Comparator.naturalOrder())))
				.orElse(mail);
	}

	/** Historikken med beskedens egen tekst på sin plads, nyeste øverst (Receive 3.2.4.3). */
	public List<MailPayload> conversationFor(Mail mail, List<MailPayload> history) {
		int own = mail.getLatestTextPayloadIndex();
		if (history.isEmpty() || own < 0) {
			return List.of();
		}
		List<MailPayload> conversation = new ArrayList<>(history);
		conversation.add(mail.getPayloads().get(own));
		// Ved samme tidspunkt står den der startede samtalen stadig først.
		conversation.sort(Comparator
				.comparing(MailPayload::getSentAt, Comparator.nullsLast(Comparator.<LocalDateTime>reverseOrder()))
				.thenComparing(MailThreadService::receivedAt)
				.thenComparing(MailPayload::getSortOrder));
		return conversation;
	}

	/**
	 * Afsnittene der skal stå under beskeden: trådens afsnit uden det der allerede vises som
	 * beskedens egen tekst, og uden de bilag der ligger i beskedens egen filliste.
	 */
	@Transactional(readOnly = true)
	public List<MailPayload> historyFor(Mail mail) {
		return segmentsFor(mail).stream()
				.filter(payload -> !mail.isOwnLatestText(payload))
				.filter(payload -> !inFileList(mail, payload))
				.toList();
	}

	/**
	 * Et bilag beskeden selv bærer står i fillisten nedenfor og skal ikke også stå i historikken.
	 * Et bilag den har båret videre fra en anden besked har ingen fil hos os og findes kun her.
	 */
	private static boolean inFileList(Mail mail, MailPayload payload) {
		return payload.isAttachment()
				&& payload.getMail() != null
				&& payload.getMail().getId() == mail.getId()
				&& mail.getReferences().stream().anyMatch(ref -> isTitled(ref, payload.getAttachmentTitle()));
	}

	/**
	 * Filen bag hvert bilagsafsnit, så den kan åbnes dér hvor den nævnes. Afsnittet peger kun på
	 * filen ved dens titel, og en henvisning til en fil fra en besked vi ikke har, har ingen.
	 */
	public Map<MailPayload, Reference> filesFor(List<MailPayload> segments) {
		Map<MailPayload, Reference> files = new LinkedHashMap<>();
		Map<Long, Map<String, Reference>> forwardedThreads = new HashMap<>();
		for (MailPayload payload : segments) {
			if (!payload.isAttachment() || payload.getMail() == null) {
				continue;
			}
			// En videresendelses egen nye fil kan hedde det samme som et videresendt bilag.
			Reference fundet = forwardedFile(payload, forwardedThreads);
			if (fundet == null) {
				fundet = fileTitled(payload.getMail(), payload);
			}
			if (fundet != null) {
				files.put(payload, fundet);
			}
		}
		return files;
	}

	/** Et videresendt bilag ligger hos den besked i den videresendte tråd der bar det, ikke hos videresendelsen. */
	private Reference forwardedFile(MailPayload payload, Map<Long, Map<String, Reference>> forwardedThreads) {
		Mail forwardedFrom = payload.getMail().getForwardedFrom();
		if (forwardedFrom == null) {
			return null;
		}
		if (payload.getIdentifier() == null) {
			for (Mail mail = forwardedFrom; mail != null; mail = mail.getForwardedFrom()) {
				Reference fundet = fileTitled(mail, payload);
				if (fundet != null) {
					return fundet;
				}
			}
			return null;
		}
		// En videresendelse peger på trådens nyeste besked, som ikke nødvendigvis er den der bar filen.
		return forwardedThreads
				.computeIfAbsent(forwardedFrom.getId(), id -> filesInThread(forwardedFrom))
				.get(payload.getIdentifier());
	}

	private static Reference fileTitled(Mail mail, MailPayload payload) {
		return mail.getReferences().stream()
				// Et link har hverken fil eller udvidelseskode, så det kan ikke åbnes herfra.
				.filter(ref -> ref.getReferenceType() == ReferenceType.BIN)
				.filter(ref -> isTitled(ref, payload.getAttachmentTitle()))
				.findFirst().orElse(null);
	}

	/** Filen bag hvert bilag i hele tråden, nøglet på afsnittets identifikator; en videresendelse bærer dem alle (Send 3.3.8.2). */
	@Transactional(readOnly = true)
	public Map<String, Reference> filesInThread(Mail mail) {
		Map<String, Reference> files = new LinkedHashMap<>();
		filesFor(segmentsFor(mail)).forEach((payload, file) -> {
			if (payload.getIdentifier() != null) {
				files.put(payload.getIdentifier(), file);
			}
		});
		return files;
	}

	/**
	 * Afsnittet bag hver fil i beskedens filliste, så forfatter og organisation kan vises ved
	 * filen. Nøglen er filens id, ikke rækken selv, så opslaget i skabelonen ikke hviler på at
	 * det er den samme instans.
	 */
	public Map<Long, MailPayload> segmentsForFiles(Mail mail) {
		Map<Long, MailPayload> fundet = new LinkedHashMap<>();
		for (Reference ref : mail.getReferences()) {
			mail.getPayloads().stream()
					// Et bilag uden data er en henvisning til en fil fra en tidligere besked; filen
					// i listen hører til det afsnit der selv bar den.
					.filter(payload -> payload.isAttachment() && payload.isAttachmentIncluded()
							&& isTitled(ref, payload.getAttachmentTitle()))
					.findFirst()
					.ifPresent(payload -> fundet.put(ref.getId(), payload));
		}
		return fundet;
	}

	private static boolean isTitled(Reference ref, String title) {
		String filename = ref.getFilename();
		if (filename == null || title == null) {
			return false;
		}
		int dot = filename.lastIndexOf('.');
		return filename.equals(title) || (dot > 0 && filename.substring(0, dot).equals(title));
	}

	/** Modtaget eller afsendt — begge dele tæller når trådens nyeste skal findes. */
	private static LocalDateTime whenItHappened(Mail mail) {
		return mail.getReceived() != null ? mail.getReceived() : mail.getSent();
	}

	/**
	 * Kopierne kan være uenige om teksten, så valget skal være det samme hver gang: afsnittet
	 * som det stod i den besked hvor det var beskedens eget, ellers den først modtagne kopi.
	 */
	private static MailPayload preferred(MailPayload existing, MailPayload candidate) {
		if (isOwnSegment(candidate) && !isOwnSegment(existing)) {
			return candidate;
		}
		if (isOwnSegment(existing) && !isOwnSegment(candidate)) {
			return existing;
		}
		return receivedAt(existing).isAfter(receivedAt(candidate)) ? candidate : existing;
	}

	private static boolean isOwnSegment(MailPayload payload) {
		Mail mail = payload.getMail();
		if (mail == null) {
			return false;
		}
		if (payload.isAttachment()) {
			return payload.isAttachmentIncluded();
		}
		return mail.getPayloads().indexOf(payload) == mail.getLatestTextPayloadIndex();
	}

	private static LocalDateTime receivedAt(MailPayload payload) {
		Mail mail = payload.getMail();
		if (mail == null || mail.getReceived() == null) {
			return LocalDateTime.MAX;
		}
		return mail.getReceived();
	}

	private static List<MailPayload> sorted(List<MailPayload> segments) {
		segments.sort(Comparator
				.comparing(MailPayload::getSentAt, Comparator.nullsLast(Comparator.naturalOrder()))
				.thenComparing(MailThreadService::receivedAt)
				.thenComparing(MailPayload::getSortOrder));
		return segments;
	}
}
