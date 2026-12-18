-- Lokationsnummeret er nøglen for importen; tomme numre må ikke flettes sammen.
ALTER TABLE recipient MODIFY ean_identifier VARCHAR(35) NULL;
UPDATE recipient SET ean_identifier = NULL WHERE ean_identifier = '';

CREATE TEMPORARY TABLE recipient_ean_dup_map AS
SELECT r.id AS dup_id, k.keeper_id AS keeper_id
FROM recipient r
JOIN (
    SELECT ean_identifier, MIN(id) AS keeper_id
    FROM recipient
    WHERE ean_identifier IS NOT NULL
    GROUP BY ean_identifier
    HAVING COUNT(*) > 1
) k ON r.ean_identifier = k.ean_identifier
WHERE r.id <> k.keeper_id;

UPDATE mail m
JOIN recipient_ean_dup_map d ON m.sender_id = d.dup_id
SET m.sender_id = d.keeper_id;

UPDATE mail m
JOIN recipient_ean_dup_map d ON m.recipient_id = d.dup_id
SET m.recipient_id = d.keeper_id;

UPDATE binary_message bm
JOIN recipient_ean_dup_map d ON bm.sender_id = d.dup_id
SET bm.sender_id = d.keeper_id;

UPDATE binary_message bm
JOIN recipient_ean_dup_map d ON bm.recipient_id = d.dup_id
SET bm.recipient_id = d.keeper_id;

DELETE r FROM recipient r
JOIN recipient_ean_dup_map d ON r.id = d.dup_id;

DROP TEMPORARY TABLE recipient_ean_dup_map;

CREATE UNIQUE INDEX ux_recipient_ean_identifier ON recipient (ean_identifier);
