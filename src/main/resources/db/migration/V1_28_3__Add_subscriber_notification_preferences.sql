ALTER TABLE inbox_subscriber
    ADD COLUMN notify_new_message BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN notify_negative_receipt BOOLEAN NOT NULL DEFAULT TRUE;

UPDATE inbox SET negative_receipt_notification = TRUE;