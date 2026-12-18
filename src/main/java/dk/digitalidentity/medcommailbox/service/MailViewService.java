package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MailPayload;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Det man ser når en besked åbnes; PDF-eksporten bygger på de samme data, så de to ligner hinanden. */
@Service
@RequiredArgsConstructor
public class MailViewService {
	private final MailThreadService mailThreadService;
	private final MedcomLogService medcomLogService;
	private final MedcomMailboxConfiguration configuration;
	private final RecipientService recipientService;

	public Map<String, Object> attributes(Mail mail) {
		Map<String, Object> attributes = new HashMap<>();
		attributes.put("mail", mail);
		attributes.put("content", mail.getContent().replace("\n", "<br/>"));
		attributes.put("log", medcomLogService.getByEnvelopeIdentifierAndLetterIdentifier(mail.getEnvelopeIdentifier(), mail.getLetterIdentifier()).orElse(null));
		List<MailPayload> threadSegments = mailThreadService.historyFor(mail);
		attributes.put("threadSegments", threadSegments);
		attributes.put("conversation", mail.isFhirMessage() ? mailThreadService.conversationFor(mail, threadSegments) : List.of());
		attributes.put("segmentFiles", mailThreadService.filesFor(threadSegments));
		attributes.put("fileSegments", mailThreadService.segmentsForFiles(mail));
		// Beskedens eget tidspunkt er afsnittets, ikke da vi hentede filen fra indbakken.
		LocalDateTime nyesteAfsnitTid = mail.getPayloads().stream()
				.map(MailPayload::getSentAt)
				.filter(Objects::nonNull)
				.max(LocalDateTime::compareTo)
				.orElse(null);
		attributes.put("nyesteAfsnitTid", nyesteAfsnitTid);
		attributes.put("modtagetTekst", nyesteAfsnitTid == null || mail.getReceived() == null
				? "Modtaget"
				: "Afsendt ifølge beskeden; modtaget "
						+ mail.getReceived().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")));
		// Postkassen er vores egen; SOR's navn foretrækkes, så modtageren står som MedCom forventer.
		String associatedEan = mail.getAssociatedIdentifier();
		attributes.put("associatedOrganisationName", recipientService.findByEanIdentifier(associatedEan)
				.filter(Recipient::isFromSor)
				.map(Recipient::getFullOrganisationName)
				.orElseGet(() -> configuration.getSenders().stream()
						.filter(sender -> sender.getEanIdentifier().equals(associatedEan))
						.map(Sender::getOrganisationName)
						.findFirst().orElse(null)));
		// En FHIR-besked bærer selv sine bilag, så deres kvittering er beskedens egen og står allerede ovenfor.
		if (mail.getBinaryMessage() != null && !mail.isFhirMessage()) {
			attributes.put("binlog", medcomLogService.getByEnvelopeIdentifierAndLetterIdentifier(mail.getBinaryMessage().getEnvelopeIdentifier(),
					mail.getBinaryMessage().getLetterIdentifier()).orElse(null));
		}
		return attributes;
	}
}
