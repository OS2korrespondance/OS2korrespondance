ALTER TABLE receipt_log ADD COLUMN gray_receipt_alarm_sent BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE monitoring_state ADD COLUMN gray_receipt_alarm_enabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE monitoring_state ADD COLUMN gray_receipt_alarm_days INT NOT NULL DEFAULT 5;

UPDATE receipt_log SET gray_receipt_alarm_sent = TRUE WHERE incomming = FALSE AND receipt_type IS NULL;