-- Beskeder med store bilag er større end databasens max_allowed_packet; de lægges i S3 i stedet.
ALTER TABLE receipt_log ADD COLUMN mail_s3_file_key VARCHAR(255) NULL;
