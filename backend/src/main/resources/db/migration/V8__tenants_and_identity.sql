-- A business is a tenant. A person (users) belongs to businesses through memberships.
CREATE TABLE tenants (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(60) NOT NULL,
  web_login BOOLEAN NOT NULL DEFAULT FALSE,
  created_at DATETIME NOT NULL
);
-- Username and password are only for the web app; the mobile number is for the phone app.
ALTER TABLE users
  DROP PRIMARY KEY,
  ADD id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY FIRST,
  ADD mobile CHAR(10) UNIQUE AFTER id,
  ADD name VARCHAR(60) AFTER mobile,
  MODIFY username VARCHAR(30) NULL,
  ADD UNIQUE KEY username (username),
  MODIFY password_hash VARCHAR(100) NULL,
  ADD super_admin BOOLEAN NOT NULL DEFAULT FALSE,
  ADD created_at DATETIME;
UPDATE users SET name = username, created_at = UTC_TIMESTAMP();
ALTER TABLE users MODIFY name VARCHAR(60) NOT NULL, MODIFY created_at DATETIME NOT NULL;
CREATE TABLE memberships (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  role VARCHAR(10) NOT NULL CHECK (role IN ('OWNER','MANAGER','STAFF')),
  staff_id BIGINT,
  UNIQUE (tenant_id, user_id),
  UNIQUE (tenant_id, staff_id),
  INDEX (user_id),
  FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
CREATE TABLE membership_branches (
  membership_id BIGINT NOT NULL,
  tenant_id BIGINT NOT NULL,
  branch_id BIGINT NOT NULL,
  PRIMARY KEY (membership_id, branch_id),
  FOREIGN KEY (membership_id) REFERENCES memberships(id) ON DELETE CASCADE,
  FOREIGN KEY (branch_id) REFERENCES branch(id) ON DELETE CASCADE
);
CREATE TABLE devices (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  name VARCHAR(60) NOT NULL,
  token_hash CHAR(64) NOT NULL UNIQUE,
  prev_token_hash CHAR(64) UNIQUE,
  rotated_at DATETIME NOT NULL,
  expires_at DATETIME NOT NULL,
  created_at DATETIME NOT NULL,
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);
-- The business that already exists becomes the one the web app works for. A new installation gets none until setup.
INSERT INTO tenants (name, web_login, created_at)
  SELECT 'My business', TRUE, UTC_TIMESTAMP() FROM DUAL WHERE EXISTS (SELECT 1 FROM users);
INSERT INTO memberships (tenant_id, user_id, role, staff_id)
  SELECT t.id, u.id, CASE WHEN u.role = 'OWNER' THEN 'OWNER' WHEN u.manager THEN 'MANAGER' ELSE 'STAFF' END, u.staff_id
  FROM users u CROSS JOIN tenants t;
INSERT INTO membership_branches (membership_id, tenant_id, branch_id)
  SELECT m.id, m.tenant_id, s.branch_id FROM memberships m JOIN staff s ON s.id = m.staff_id
  WHERE m.role = 'MANAGER' AND s.branch_id IS NOT NULL;
ALTER TABLE users DROP FOREIGN KEY users_ibfk_1;
ALTER TABLE users DROP COLUMN role, DROP COLUMN staff_id, DROP COLUMN manager;
