package dk.digitalidentity.medcommailbox.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "monitoring_state")
public class MonitoringState {

	@Id
	private Long id = 1L;

	@Column(name = "last_seen")
	private LocalDateTime lastSeen;

	@Column(name = "uptime_seconds")
	private Long uptimeSeconds;

	@Column(name = "previous_uptime_seconds")
	private Long previousUptimeSeconds;

	@Column(name = "paths_json", columnDefinition = "TEXT")
	private String pathsJson;

	@Column(name = "previous_paths_json", columnDefinition = "TEXT")
	private String previousPathsJson;

	@Column(name = "last_alarm_sent")
	private LocalDateTime lastAlarmSent;

	@Column(name = "alarm_interval_minutes", nullable = false)
	private int alarmIntervalMinutes = 180;

	// MedcomFileSync's standard-cron kører ikke mellem 00 og 05
	@Column(name = "quiet_start_hour")
	private Integer quietStartHour = 0;

	@Column(name = "quiet_end_hour")
	private Integer quietEndHour = 5;

	@Column(name = "last_error_alarm_sent")
	private LocalDateTime lastErrorAlarmSent;

	@Column(name = "last_error_alarm_key")
	private String lastErrorAlarmKey;

	@Column(name = "gray_receipt_alarm_enabled", nullable = false)
	private boolean grayReceiptAlarmEnabled;

	@Column(name = "gray_receipt_alarm_days", nullable = false)
	private int grayReceiptAlarmDays = 5;

	@Column(name = "sor_last_import")
	private LocalDateTime sorLastImport;
}
