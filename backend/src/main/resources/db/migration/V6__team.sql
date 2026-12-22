CREATE TABLE branch (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(40) NOT NULL UNIQUE,
  lat DOUBLE,
  lng DOUBLE
);
ALTER TABLE staff ADD branch_id BIGINT, ADD CONSTRAINT staff_branch FOREIGN KEY (branch_id) REFERENCES branch(id);
-- A manager approves check-ins and leave and edits attendance for the other people in their branch.
ALTER TABLE users ADD manager BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE settings ADD leave_days INT NOT NULL DEFAULT 12;
CREATE TABLE leave_request (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  staff_id BIGINT NOT NULL,
  from_date DATE NOT NULL,
  to_date DATE NOT NULL,
  reason VARCHAR(200) NOT NULL,
  status VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPROVED','REJECTED')),
  decided_by VARCHAR(30),
  created_at DATETIME NOT NULL,
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
-- Alerts shown to a staff member in the app.
CREATE TABLE notice (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  staff_id BIGINT NOT NULL,
  at DATETIME NOT NULL,
  kind VARCHAR(20) NOT NULL,
  detail VARCHAR(100) NOT NULL,
  seen BOOLEAN NOT NULL DEFAULT FALSE,
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
