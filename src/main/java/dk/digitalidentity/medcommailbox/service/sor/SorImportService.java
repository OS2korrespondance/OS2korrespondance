package dk.digitalidentity.medcommailbox.service.sor;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.dao.RecipientDao;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.enums.AuditLogOperation;
import dk.digitalidentity.medcommailbox.model.entity.enums.IdentifierCode;
import dk.digitalidentity.medcommailbox.service.AuditLogService;
import dk.digitalidentity.medcommailbox.service.MonitoringService;
import dk.digitalidentity.medcommailbox.service.sor.SorSelection.SorRecipient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLConnection;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class SorImportService {

	private final MedcomMailboxConfiguration config;
	private final RecipientDao recipientDao;
	private final JdbcTemplate jdbcTemplate;
	private final PlatformTransactionManager transactionManager;
	private final MonitoringService monitoringService;
	private final AuditLogService auditLogService;

	private final AtomicBoolean running = new AtomicBoolean();

	record Counts(int selectable, int created, int changed, int deactivated) {
	}

	record Update(Recipient recipient, SorRecipient sor) {
	}

	record Plan(List<SorRecipient> toCreate, List<Update> toUpdate, List<Recipient> toDeactivate) {
	}

	static class TooManyDeactivatedException extends RuntimeException {
		TooManyDeactivatedException(long deactivated, long active) {
			super("importen ville deaktivere " + deactivated + " af " + active + " modtagere fra SOR");
		}
	}

	public void importIfNotDoneSince(LocalDateTime since) {
		LocalDateTime last = monitoringService.getOrCreateState().getSorLastImport();
		if (last == null || last.isBefore(since)) {
			run();
		}
	}

	public void run() {
		if (!running.compareAndSet(false, true)) {
			log.info("SOR-import kører allerede");
			return;
		}
		try {
			SorSelection.Result result;
			try (InputStream zip = open(config.getSor().getUrl())) {
				result = SorSelection.select(SorExtract.read(zip, LocalDate.now()));
			}
			LocalDateTime now = LocalDateTime.now();
			// Alt i én transaktion, så en fejl efterlader den forrige liste; alarm og auditlog skal ligge udenfor.
			Counts counts = new TransactionTemplate(transactionManager).execute(status -> {
				Counts applied = apply(result, now);
				monitoringService.recordSorImport(now);
				return applied;
			});
			String details = "Valgbare modtagere: " + counts.selectable() + ", nye: " + counts.created()
					+ ", ændrede: " + counts.changed() + ", deaktiverede: " + counts.deactivated();
			auditLogService.logSystem(AuditLogOperation.SOR_IMPORT, details);
			log.info("SOR-import gennemført. {}", details);
		} catch (Exception e) {
			log.error("SOR-import fejlede; modtagerlisten er uændret", e);
			monitoringService.sendSystemAlarm("SOR-importen fejlede, og modtagerlisten er ikke opdateret: " + e.getMessage());
		} finally {
			running.set(false);
		}
	}

	private static InputStream open(String url) throws IOException {
		URLConnection connection = URI.create(url).toURL().openConnection();
		connection.setConnectTimeout(30_000);
		connection.setReadTimeout(120_000);
		return connection.getInputStream();
	}

	static Plan plan(Collection<Recipient> existing, List<SorRecipient> selectable, int maxDeactivationPercent) {
		Map<String, Recipient> byEan = new HashMap<>();
		existing.stream().filter(r -> r.getEanIdentifier() != null).forEach(r -> byEan.put(r.getEanIdentifier(), r));
		Set<String> selectableEans = selectable.stream().map(SorRecipient::ean).collect(Collectors.toSet());

		List<Recipient> toDeactivate = existing.stream()
				.filter(r -> r.isActive() && !selectableEans.contains(r.getEanIdentifier()))
				.toList();
		// En afkortet fil må ikke tømme listen; ved første import er ingen aktive fra SOR, og så ryddes de manuelle væk.
		long activeFromSor = existing.stream().filter(r -> r.isActive() && r.isFromSor()).count();
		long deactivatedFromSor = toDeactivate.stream().filter(Recipient::isFromSor).count();
		if (activeFromSor > 0 && deactivatedFromSor * 100 > activeFromSor * maxDeactivationPercent) {
			throw new TooManyDeactivatedException(deactivatedFromSor, activeFromSor);
		}

		List<SorRecipient> toCreate = new ArrayList<>();
		List<Update> toUpdate = new ArrayList<>();
		for (SorRecipient sor : selectable) {
			Recipient recipient = byEan.get(sor.ean());
			if (recipient == null) {
				toCreate.add(sor);
			} else if (!matches(sor, recipient)) {
				toUpdate.add(new Update(recipient, sor));
			}
		}
		return new Plan(toCreate, toUpdate, toDeactivate);
	}

	Counts apply(SorSelection.Result result, LocalDateTime now) {
		Plan plan = plan(recipientDao.findAll(), result.recipients(), config.getSor().getMaxDeactivationPercent());
		for (SorRecipient sor : plan.toCreate()) {
			Recipient recipient = new Recipient();
			recipient.setEanIdentifier(sor.ean());
			copy(sor, recipient);
			recipient.setSorUpdated(now);
			recipientDao.save(recipient);
		}
		for (Update update : plan.toUpdate()) {
			copy(update.sor(), update.recipient());
			update.recipient().setSorUpdated(now);
		}
		for (Recipient recipient : plan.toDeactivate()) {
			recipient.setActive(false);
			if (recipient.isFromSor()) {
				recipient.setSorUpdated(now);
			}
		}

		// JDBC-batch: SorUnit har tildelt id, så save() ville slå hver af de ca. 38.000 rækker op først.
		jdbcTemplate.update("DELETE FROM sor_unit");
		jdbcTemplate.batchUpdate(
				"INSERT INTO sor_unit (sor_id, sor_type, name, entity_type, ydernummer, ean_location_code) VALUES (?, ?, ?, ?, ?, ?)",
				result.units(), 1000, (ps, unit) -> {
					ps.setString(1, unit.getSorId());
					ps.setString(2, unit.getSorType());
					ps.setString(3, StringUtils.truncate(unit.getName(), 255));
					ps.setString(4, StringUtils.truncate(unit.getEntityType(), 255));
					ps.setString(5, unit.getYdernummer());
					ps.setString(6, unit.getEanLocationCode());
				});

		return new Counts(result.recipients().size(), plan.toCreate().size(), plan.toUpdate().size(), plan.toDeactivate().size());
	}

	static boolean matches(SorRecipient sor, Recipient recipient) {
		Recipient wanted = new Recipient();
		copy(sor, wanted);
		return sorFields(wanted).equals(sorFields(recipient));
	}

	static void copy(SorRecipient sor, Recipient r) {
		r.setActive(true);
		r.setIdentifier(sor.sorCode());
		r.setIdentifierCode(IdentifierCode.sorkode);
		r.setSorCode(sor.sorCode());
		r.setFullOrganisationName(StringUtils.truncate(sor.name(), 255));
		r.setShortOrganisationName(StringUtils.truncate(sor.name(), 35));
		r.setEntityType(sor.entityType());
		r.setInstitutionName(sor.institutionName());
		r.setStreetName(sor.street());
		r.setPostcodeIdentifier(sor.postcode());
		r.setDistrictName(sor.district());
		r.setRegionId(sor.regionId());
		r.setCanReceiveAttachments(sor.canReceiveAttachments());
		r.setSearchText(sor.searchText());
	}

	private static List<Object> sorFields(Recipient r) {
		return Arrays.asList(r.isActive(), r.getIdentifier(), r.getIdentifierCode(), r.getSorCode(),
				r.getFullOrganisationName(), r.getShortOrganisationName(), r.getEntityType(), r.getInstitutionName(),
				r.getStreetName(), r.getPostcodeIdentifier(), r.getDistrictName(), r.getRegionId(),
				r.isCanReceiveAttachments(), r.getSearchText());
	}
}
