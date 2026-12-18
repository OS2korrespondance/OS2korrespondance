-- Et bilag uden data er en henvisning til en fil fra en tidligere besked, ikke en vedhæftning her.
ALTER TABLE mail_payload ADD COLUMN attachment_included BIT(1) NOT NULL DEFAULT 0;
