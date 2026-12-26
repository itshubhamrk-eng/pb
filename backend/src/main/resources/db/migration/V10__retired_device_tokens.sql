-- Every refresh token a phone has had, not only the last one, so that a copied one is recognised whenever it comes back.
CREATE TABLE device_tokens (
  device_id BIGINT NOT NULL,
  token_hash CHAR(64) NOT NULL UNIQUE,
  retired_at DATETIME NOT NULL,
  PRIMARY KEY (device_id, token_hash),
  FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE CASCADE
);
INSERT INTO device_tokens (device_id, token_hash, retired_at)
  SELECT id, prev_token_hash, rotated_at FROM devices WHERE prev_token_hash IS NOT NULL;
ALTER TABLE devices DROP COLUMN prev_token_hash, DROP COLUMN rotated_at;
