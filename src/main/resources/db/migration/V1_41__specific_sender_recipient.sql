-- Specifik afsender og modtager på en CareCommunication, som de vises for brugeren; navne og CareTeam-navne har ingen længdegrænse.
ALTER TABLE mail ADD COLUMN specific_sender TEXT NULL;
ALTER TABLE mail ADD COLUMN specific_recipient TEXT NULL;
