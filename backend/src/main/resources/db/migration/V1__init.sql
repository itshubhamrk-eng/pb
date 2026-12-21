CREATE TABLE staff (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(40) NOT NULL,
  job VARCHAR(30) NOT NULL,
  pay_type VARCHAR(10) NOT NULL CHECK (pay_type IN ('monthly','daily')),
  rate INT NOT NULL CHECK (rate > 0),
  advance_balance INT NOT NULL DEFAULT 0 CHECK (advance_balance >= 0),
  installment INT NOT NULL DEFAULT 0 CHECK (installment >= 0)
);
CREATE TABLE users (
  username VARCHAR(30) PRIMARY KEY,
  password_hash VARCHAR(100) NOT NULL,
  role VARCHAR(10) NOT NULL CHECK (role IN ('OWNER','STAFF')),
  staff_id BIGINT UNIQUE,
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
CREATE TABLE attendance (
  staff_id BIGINT NOT NULL,
  work_date DATE NOT NULL,
  status CHAR(1) CHECK (status IN ('P','L','H','A','V')),
  ot_hours DECIMAL(4,1) NOT NULL DEFAULT 0,
  check_in CHAR(5),
  requested_at CHAR(5),
  pending_note VARCHAR(80),
  PRIMARY KEY (staff_id, work_date),
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
CREATE TABLE advances (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  staff_id BIGINT NOT NULL,
  amount INT NOT NULL CHECK (amount > 0),
  installment INT NOT NULL CHECK (installment > 0),
  given_on DATE NOT NULL,
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
CREATE TABLE payslips (
  staff_id BIGINT NOT NULL,
  pay_month CHAR(7) NOT NULL,
  base INT NOT NULL, overtime INT NOT NULL, fine INT NOT NULL, advance INT NOT NULL, net INT NOT NULL,
  present INT NOT NULL, late INT NOT NULL, half INT NOT NULL, absent INT NOT NULL, leave_days INT NOT NULL,
  ot_hours DECIMAL(6,1) NOT NULL,
  PRIMARY KEY (staff_id, pay_month),
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
CREATE TABLE settings (
  id TINYINT PRIMARY KEY,
  late_fine INT NOT NULL,
  radius INT NOT NULL,
  shop_lat DOUBLE,
  shop_lng DOUBLE
);
INSERT INTO settings (id, late_fine, radius) VALUES (1, 50, 100);
