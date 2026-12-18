-- Hver modtaget kvittering får sin egen række, så en ny ikke overskriver den forrige (Acknowledgement Receive 3.4.2).
CREATE TABLE received_receipt (
    id                      BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    receipt_log_id          BIGINT NOT NULL,
    received_tts            DATETIME NOT NULL,
    receipt_type            VARCHAR(255) NOT NULL,
    negative_receipt_reason TEXT NULL,
    receipt_s3_file_key     VARCHAR(500) NULL,
    receipt_xml             TEXT NULL,
    CONSTRAINT fk_received_receipt_log FOREIGN KEY (receipt_log_id) REFERENCES receipt_log(id) ON DELETE CASCADE
);

-- Den kvittering loggen allerede bærer, bliver første række, så en ny efter udrulningen ikke skjuler den.
INSERT INTO received_receipt (receipt_log_id, received_tts, receipt_type, negative_receipt_reason, receipt_s3_file_key, receipt_xml)
SELECT id, COALESCE(receipt_tts, mail_tts, NOW()), receipt_type, negative_receipt_reason, receipt_s3_file_key, receipt_xml
FROM receipt_log
WHERE incomming = 0 AND receipt_type IS NOT NULL;
