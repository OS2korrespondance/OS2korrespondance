-- Modtagerlisten fyldes fra SOR; rækker uden for SOR beholdes for de beskeder der peger på dem.

ALTER TABLE recipient ADD COLUMN sor_code VARCHAR(20) NULL;
ALTER TABLE recipient ADD COLUMN entity_type VARCHAR(255) NULL;
ALTER TABLE recipient ADD COLUMN institution_name VARCHAR(255) NULL;
ALTER TABLE recipient ADD COLUMN region_id VARCHAR(20) NULL;
ALTER TABLE recipient ADD COLUMN can_receive_attachments BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE recipient ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE recipient ADD COLUMN sor_updated DATETIME NULL;
ALTER TABLE recipient ADD COLUMN search_text TEXT NULL;

-- Indtil første import er gennemført, skal de eksisterende modtagere kunne søges frem.
UPDATE recipient SET search_text = LOWER(CONCAT_WS(' ', full_organisation_name, street_name, postcode_identifier,
    district_name, ean_identifier, identifier));

-- Nye rækker oprettes af indgående beskeder og kan ikke vælges; kun importen gør dem aktive.
ALTER TABLE recipient ALTER COLUMN active SET DEFAULT FALSE;
