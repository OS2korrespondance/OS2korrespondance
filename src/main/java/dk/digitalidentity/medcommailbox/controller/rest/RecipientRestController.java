package dk.digitalidentity.medcommailbox.controller.rest;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.security.RequireSendAccess;
import dk.digitalidentity.medcommailbox.security.SecurityUtil;
import dk.digitalidentity.medcommailbox.service.RecipientService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@RequireSendAccess
@RestController
@RequiredArgsConstructor
public class RecipientRestController {

	private final RecipientService recipientService;
	private final MedcomMailboxConfiguration configuration;

	public record RecipientHit(String ean, String name, String description, boolean canReceiveAttachments) {
		static RecipientHit of(Recipient r) {
			return new RecipientHit(r.getEanIdentifier(), r.getFullOrganisationName(), describe(r), !r.attachmentsBlocked());
		}
	}

	/** Uden søgetekst er svaret de modtagere afsenderen senest har skrevet til. */
	@GetMapping("/rest/recipients/search")
	public List<RecipientHit> search(@RequestParam(required = false) String q, @RequestParam(required = false) String sender) {
		return recipientService.search(q, senderEan(sender)).stream().map(RecipientHit::of).toList();
	}

	private String senderEan(String senderIdentifier) {
		Set<String> constraints = SecurityUtil.getLocationNumberConstraint(configuration.getLocationNumberConstraintName(), configuration);
		return configuration.getSenders().stream()
				.filter(s -> constraints.contains(s.getEanIdentifier()))
				.filter(s -> Objects.equals(s.getIdentifier(), senderIdentifier))
				.map(Sender::getEanIdentifier)
				.findFirst().orElse(null);
	}

	// Enhedsnavnet alene er ofte tvetydigt ("Sundhedsplejen"); institutionen står kun med, når den siger noget nyt.
	static String describe(Recipient r) {
		String institution = StringUtils.equalsIgnoreCase(r.getInstitutionName(), r.getFullOrganisationName()) ? null : r.getInstitutionName();
		String place = Stream.of(r.getStreetName(), Stream.of(r.getPostcodeIdentifier(), r.getDistrictName())
						.filter(Objects::nonNull).collect(Collectors.joining(" ")))
				.filter(StringUtils::isNotBlank).collect(Collectors.joining(", "));
		return Stream.of(r.getEntityType(), institution, place, "lokationsnr. " + r.getEanIdentifier())
				.filter(StringUtils::isNotBlank)
				.collect(Collectors.joining(" · "));
	}
}
