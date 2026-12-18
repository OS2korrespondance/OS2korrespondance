-- Afsnittets egen afsenderorganisation og bilagets oprettelsestid, som protokollen kræver vist.
ALTER TABLE mail_payload ADD COLUMN author_organisation VARCHAR(255) NULL;
ALTER TABLE mail_payload ADD COLUMN attachment_created DATETIME NULL;
ALTER TABLE mail_payload ADD COLUMN attachment_url VARCHAR(255) NULL;
