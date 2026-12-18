package dk.digitalidentity.medcommailbox.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class MonitoringServiceTest {

	private static final LocalDateTime LAST_RUN_BEFORE_NIGHT = LocalDateTime.of(2026, 10, 7, 23, 55);

	@Test
	void noAlarmDuringQuietHours() {
		assertThat(MonitoringService.isOverdue(LAST_RUN_BEFORE_NIGHT, LocalDateTime.of(2026, 10, 8, 3, 15), 0, 5)).isFalse();
	}

	@Test
	void alarmWhenNotReportingAfterQuietHours() {
		assertThat(MonitoringService.isOverdue(LAST_RUN_BEFORE_NIGHT, LocalDateTime.of(2026, 10, 8, 5, 10), 0, 5)).isFalse();
		assertThat(MonitoringService.isOverdue(LAST_RUN_BEFORE_NIGHT, LocalDateTime.of(2026, 10, 8, 5, 20), 0, 5)).isTrue();
	}

	@Test
	void quietHoursAcrossMidnight() {
		LocalDateTime lastSeen = LocalDateTime.of(2026, 10, 7, 21, 55);
		assertThat(MonitoringService.isOverdue(lastSeen, LocalDateTime.of(2026, 10, 7, 23, 30), 22, 6)).isFalse();
		assertThat(MonitoringService.isOverdue(lastSeen, LocalDateTime.of(2026, 10, 8, 6, 20), 22, 6)).isTrue();
	}
}
