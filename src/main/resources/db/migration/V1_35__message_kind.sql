-- Ny, svar eller videresendt: MedComs Provenance-aktivitet på beskedens nyeste afsnit.
ALTER TABLE mail ADD COLUMN message_kind VARCHAR(20) NULL;
