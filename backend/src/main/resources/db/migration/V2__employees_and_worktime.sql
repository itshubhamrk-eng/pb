CREATE TABLE shift (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(30) NOT NULL UNIQUE,
  start_time CHAR(5) NOT NULL,
  end_time CHAR(5) NOT NULL,
  grace_minutes INT NOT NULL DEFAULT 10,
  weekly_off TINYINT CHECK (weekly_off BETWEEN 1 AND 7)
);
ALTER TABLE staff
  ADD phone VARCHAR(20) NOT NULL DEFAULT '',
  ADD address VARCHAR(200) NOT NULL DEFAULT '',
  ADD joining_date DATE,
  ADD exit_date DATE,
  ADD emergency_name VARCHAR(40) NOT NULL DEFAULT '',
  ADD emergency_phone VARCHAR(20) NOT NULL DEFAULT '',
  ADD active BOOLEAN NOT NULL DEFAULT TRUE,
  ADD shift_id BIGINT,
  ADD FOREIGN KEY (shift_id) REFERENCES shift(id) ON DELETE SET NULL;
ALTER TABLE attendance
  ADD check_out CHAR(5),
  ADD worked_minutes INT,
  ADD note VARCHAR(200);
CREATE TABLE holiday (
  day DATE PRIMARY KEY,
  name VARCHAR(40) NOT NULL
);
-- One row for every check-in and check-out. Never updated. Times are UTC.
CREATE TABLE punch (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  staff_id BIGINT NOT NULL,
  at DATETIME NOT NULL,
  kind VARCHAR(3) NOT NULL CHECK (kind IN ('IN','OUT')),
  lat DOUBLE,
  lng DOUBLE,
  away_m BIGINT,
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
CREATE TABLE audit_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  at DATETIME NOT NULL,
  username VARCHAR(30) NOT NULL,
  action VARCHAR(40) NOT NULL,
  subject VARCHAR(80) NOT NULL,
  details VARCHAR(2000) NOT NULL
);
