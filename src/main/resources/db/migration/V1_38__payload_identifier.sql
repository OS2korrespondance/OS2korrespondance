-- Afsnittets egen identifikator, så det samme afsnit kun vises én gang i en tråd.
ALTER TABLE mail_payload ADD COLUMN identifier VARCHAR(255) NULL;
CREATE INDEX idx_mail_conversation ON mail (conversation_id);
