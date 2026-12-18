delete from auditlog;
delete from receipt_log;
-- En videresendelse peger på en ældre besked, og fremmednøglen har ingen ON DELETE-regel.
update mail set forwarded_from = null;
delete from mail;
delete from reference;
delete from binary_message;
delete from `binary`;
-- Fejlede filer der stadig ligger i S3-indbakken, bliver læst ind igen.
delete from failed_s3_key_pool;
