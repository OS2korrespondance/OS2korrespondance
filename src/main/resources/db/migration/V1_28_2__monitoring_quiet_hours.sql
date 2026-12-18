ALTER TABLE monitoring_state ADD COLUMN quiet_start_hour INT NULL DEFAULT 0;
ALTER TABLE monitoring_state ADD COLUMN quiet_end_hour INT NULL DEFAULT 5;
