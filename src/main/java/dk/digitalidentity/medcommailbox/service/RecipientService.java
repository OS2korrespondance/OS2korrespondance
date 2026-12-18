package dk.digitalidentity.medcommailbox.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import dk.digitalidentity.medcommailbox.dao.MailDao;
import dk.digitalidentity.medcommailbox.dao.SorUnitDao;
import dk.digitalidentity.medcommailbox.model.entity.SorUnit;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.constraints.NotNull;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import dk.digitalidentity.medcommailbox.dao.RecipientDao;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.util.YdernummerUtil;

@Service
@Validated
public class RecipientService {

	static final int MAX_HITS = 20;
	static final int MAX_RECENT = 10;
	// Hvem afsenderen har skrevet til, ses kun et år tilbage, så opslaget ved hvert tastetryk ikke vokser med historikken.
	static final int MAX_USED = 200;
	// SOR's region "Andet" samler enheder uden region og siger intet om nærhed.
	static final String REGION_OTHER = "1";

	@Autowired
	private RecipientDao recipientDao;
	@Autowired
	private MailDao mailDao;
	@Autowired
	private SorUnitDao sorUnitDao;

	public Optional<Recipient> findByEanIdentifier(String eanIdentifier) {
		if (eanIdentifier == null || eanIdentifier.isBlank()) {
			return Optional.empty();
		}
		return recipientDao.findByEanIdentifier(eanIdentifier);
	}

	public Recipient save(Recipient recipient) {
		return recipientDao.save(recipient);
	}

	public Optional<Recipient> findById(@NotNull Long id) {
		return recipientDao.findById(id);
	}

	/** Borgerens læge som valgbar modtager, når ydernummeret peger på præcis ét lokationsnummer. */
	public Optional<Recipient> findSelectableByYdernummer(String ydernummer) {
		List<Recipient> selectable = sorUnitDao.findByYdernummer(YdernummerUtil.normalize(ydernummer)).stream()
				.map(SorUnit::getEanLocationCode)
				.distinct()
				.map(this::findByEanIdentifier)
				.flatMap(Optional::stream)
				.filter(Recipient::isActive)
				.toList();
		return selectable.size() == 1 ? Optional.of(selectable.get(0)) : Optional.empty();
	}

	public Optional<String> findSorUnitName(String sorId) {
		return sorId == null ? Optional.empty() : sorUnitDao.findById(sorId).map(SorUnit::getName);
	}

	public List<Recipient> recentFor(String senderEan) {
		List<Long> ids = writtenTo(senderEan, MAX_RECENT * 3);
		Map<Long, Recipient> byId = recipientDao.findAllById(ids.stream().limit(MAX_RECENT * 3L).toList()).stream()
				.collect(Collectors.toMap(Recipient::getId, Function.identity()));
		return ids.stream()
				.map(byId::get)
				.filter(r -> r != null && r.isActive())
				.limit(MAX_RECENT)
				.toList();
	}

	public List<Recipient> search(String query, String senderEan) {
		List<String> tokens = tokens(query);
		if (tokens.isEmpty()) {
			return recentFor(senderEan);
		}
		Set<Long> used = new HashSet<>(writtenTo(senderEan, MAX_USED));
		String region = findByEanIdentifier(senderEan).map(Recipient::getRegionId)
				.filter(r -> !REGION_OTHER.equals(r)).orElse(null);

		Specification<Recipient> matching = matching(tokens);
		PageRequest firstHits = PageRequest.of(0, MAX_HITS, Sort.by("fullOrganisationName"));
		Map<Long, Recipient> candidates = new LinkedHashMap<>();
		if (!used.isEmpty()) {
			recipientDao.findAll(matching.and((root, q, cb) -> root.get("id").in(used))).forEach(r -> candidates.put(r.getId(), r));
		}
		if (region != null) {
			recipientDao.findAll(matching.and((root, q, cb) -> cb.equal(root.get("regionId"), region)), firstHits)
					.forEach(r -> candidates.putIfAbsent(r.getId(), r));
		}
		recipientDao.findAll(matching, firstHits).forEach(r -> candidates.putIfAbsent(r.getId(), r));

		List<Recipient> ranked = new ArrayList<>(candidates.values());
		ranked.sort(ranking(used, region));
		return ranked.stream().limit(MAX_HITS).toList();
	}

	private List<Long> writtenTo(String senderEan, int max) {
		if (senderEan == null) {
			return List.of();
		}
		return mailDao.findRecipientIdsWrittenToBy(senderEan, LocalDateTime.now().minusYears(1), PageRequest.of(0, max));
	}

	static Comparator<Recipient> ranking(Set<Long> used, String senderRegion) {
		return Comparator.comparingInt((Recipient r) -> used.contains(r.getId()) ? 0
						: senderRegion != null && senderRegion.equals(r.getRegionId()) ? 1 : 2)
				.thenComparing(Recipient::getFullOrganisationName, String.CASE_INSENSITIVE_ORDER);
	}

	private static Specification<Recipient> matching(List<String> tokens) {
		return (root, q, cb) -> {
			List<Predicate> predicates = new ArrayList<>();
			predicates.add(cb.isTrue(root.get("active")));
			for (String token : tokens) {
				predicates.add(cb.like(root.get("searchText"), "%" + escapeLike(token) + "%", '\\'));
			}
			return cb.and(predicates.toArray(Predicate[]::new));
		};
	}

	private static List<String> tokens(String query) {
		if (query == null) {
			return List.of();
		}
		return Arrays.stream(query.toLowerCase(Locale.ROOT).trim().split("\\s+"))
				.filter(t -> !t.isEmpty())
				.toList();
	}

	private static String escapeLike(String token) {
		return token.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}
}
