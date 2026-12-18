CREATE INDEX ix_mail_associated_identifier ON mail (associated_identifier);

CREATE TABLE sor_unit (
    sor_id            VARCHAR(20) NOT NULL PRIMARY KEY,
    sor_type          VARCHAR(2) NOT NULL,
    name              VARCHAR(255) NOT NULL,
    entity_type       VARCHAR(255) NULL,
    ydernummer        VARCHAR(9) NULL,
    ean_location_code VARCHAR(20) NOT NULL,
    INDEX ix_sor_unit_ydernummer (ydernummer),
    INDEX ix_sor_unit_ean_location_code (ean_location_code)
);

ALTER TABLE monitoring_state ADD COLUMN sor_last_import DATETIME NULL;
