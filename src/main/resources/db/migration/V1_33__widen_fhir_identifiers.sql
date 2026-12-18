-- FHIR-id'er må være 64 tegn; MedComs egne Bundle.id'er er længere end de 50 vi havde.
ALTER TABLE mail MODIFY envelope_identifier VARCHAR(64) NULL;
ALTER TABLE mail MODIFY letter_identifier VARCHAR(64) NULL;
ALTER TABLE receipt_log MODIFY envelope_identifier VARCHAR(64) NULL;
ALTER TABLE receipt_log MODIFY letter_identifier VARCHAR(64) NULL;

-- FHIR's topic.text har ingen længdegrænse; 70 tegn var OIOXML-emnets.
ALTER TABLE mail MODIFY subject VARCHAR(255) NOT NULL;
