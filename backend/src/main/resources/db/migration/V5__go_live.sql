-- A session is valid only while it carries the user's current stamp; changing a password gives a new one.
ALTER TABLE users ADD stamp BIGINT NOT NULL DEFAULT 0;
ALTER TABLE staff ADD consent_at DATETIME;
ALTER TABLE punch ADD work_date DATE, ADD selfie CHAR(36);
ALTER TABLE settings ADD selfie_days INT NOT NULL DEFAULT 90;
