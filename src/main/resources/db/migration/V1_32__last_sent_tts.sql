-- Ikke bagudfyldt: beskeder sendt før denne kolonne fandtes skal ikke gensendes ved første kørsel.
ALTER TABLE receipt_log ADD COLUMN last_sent_tts DATETIME NULL;
