-- Samtidige uploads til samme gruppe kunne oprette gruppen to gange; behold laveste id.
DELETE a FROM api_message a
JOIN api_message b ON a.group_id = b.group_id AND a.id > b.id;

ALTER TABLE api_message ADD CONSTRAINT uk_api_message_group_id UNIQUE (group_id);
