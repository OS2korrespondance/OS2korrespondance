-- Samtidig modtagelse på flere instanser kunne oprette samme afsender to gange; behold laveste id.

CREATE TEMPORARY TABLE recipient_dup_map AS
SELECT r.id AS dup_id, k.keeper_id AS keeper_id
FROM recipient r
JOIN (
    SELECT identifier, identifier_code, MIN(id) AS keeper_id
    FROM recipient
    -- NULL-identifiers er urelaterede og må ikke flettes.
    WHERE identifier IS NOT NULL
    GROUP BY identifier, identifier_code
    HAVING COUNT(*) > 1
) k ON r.identifier = k.identifier
   AND r.identifier_code = k.identifier_code
WHERE r.id <> k.keeper_id;

UPDATE mail m
JOIN recipient_dup_map d ON m.sender_id = d.dup_id
SET m.sender_id = d.keeper_id;

UPDATE mail m
JOIN recipient_dup_map d ON m.recipient_id = d.dup_id
SET m.recipient_id = d.keeper_id;

UPDATE binary_message bm
JOIN recipient_dup_map d ON bm.sender_id = d.dup_id
SET bm.sender_id = d.keeper_id;

UPDATE binary_message bm
JOIN recipient_dup_map d ON bm.recipient_id = d.dup_id
SET bm.recipient_id = d.keeper_id;

DELETE r FROM recipient r
JOIN recipient_dup_map d ON r.id = d.dup_id;

DROP TEMPORARY TABLE recipient_dup_map;
