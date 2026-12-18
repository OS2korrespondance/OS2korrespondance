ALTER TABLE mail ADD COLUMN category VARCHAR(50) NULL;
ALTER TABLE mail ADD COLUMN author_name VARCHAR(255) NULL;
ALTER TABLE mail ADD COLUMN author_role VARCHAR(50) NULL;
ALTER TABLE mail ADD COLUMN author_role_text VARCHAR(255) NULL;
ALTER TABLE mail ADD COLUMN author_phone VARCHAR(20) NULL;
ALTER TABLE mail ADD COLUMN conversation_id VARCHAR(100) NULL;
ALTER TABLE mail MODIFY envelope_identifier VARCHAR(50) NULL;
ALTER TABLE mail MODIFY letter_identifier VARCHAR(50) NULL;

ALTER TABLE patient MODIFY episode_of_care_status_code VARCHAR(255) NULL;

ALTER TABLE receipt_log ADD COLUMN message_format VARCHAR(36) NULL;
ALTER TABLE receipt_log MODIFY envelope_identifier VARCHAR(50) NULL;
ALTER TABLE receipt_log MODIFY letter_identifier VARCHAR(50) NULL;
ALTER TABLE receipt_log MODIFY negative_receipt_reason TEXT NULL;
ALTER TABLE receipt_log MODIFY mail_xml LONGTEXT NULL;

ALTER TABLE user_profiles ADD COLUMN author_name VARCHAR(255) NULL;
ALTER TABLE user_profiles ADD COLUMN author_role VARCHAR(50) NULL;
ALTER TABLE user_profiles ADD COLUMN author_role_text VARCHAR(255) NULL;
ALTER TABLE user_profiles ADD COLUMN author_phone VARCHAR(20) NULL;

ALTER TABLE mail ADD COLUMN forwarded_from BIGINT NULL;
ALTER TABLE mail ADD CONSTRAINT fk_mail_forwarded_from
    FOREIGN KEY (forwarded_from) REFERENCES mail(id);

CREATE TABLE mail_payload (
                              id BIGINT NOT NULL AUTO_INCREMENT,
                              mail_id BIGINT NOT NULL,
                              sort_order INT NOT NULL,
                              sent_at DATETIME NULL,
                              content TEXT NULL,
                              attachment_title VARCHAR(255) NULL,
                              author_name VARCHAR(255) NULL,
                              author_role VARCHAR(64) NULL,
                              author_role_text VARCHAR(255) NULL,
                              author_phone VARCHAR(64) NULL,
                              PRIMARY KEY (id),
                              CONSTRAINT fk_mail_payload_mail FOREIGN KEY (mail_id) REFERENCES mail(id) ON DELETE CASCADE
);
CREATE INDEX idx_mail_payload_mail ON mail_payload(mail_id);

