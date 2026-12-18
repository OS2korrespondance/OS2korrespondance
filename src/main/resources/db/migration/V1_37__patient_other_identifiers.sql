-- En patient kan bære både CPR, X-eCPR og D-eCPR; vi viser ét og gemmer resten så de kan ses.
ALTER TABLE patient ADD COLUMN other_identifiers VARCHAR(255) NULL;
