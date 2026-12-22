-- staff.pay_type and staff.rate stay as the starting salary. A revision replaces them from its month onwards.
CREATE TABLE salary_revision (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  staff_id BIGINT NOT NULL,
  effective_month CHAR(7) NOT NULL,
  pay_type VARCHAR(10) NOT NULL CHECK (pay_type IN ('monthly','daily')),
  rate INT NOT NULL CHECK (rate > 0),
  reason VARCHAR(200) NOT NULL,
  UNIQUE (staff_id, effective_month),
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
CREATE TABLE adjustment (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  staff_id BIGINT NOT NULL,
  pay_month CHAR(7) NOT NULL,
  kind VARCHAR(10) NOT NULL CHECK (kind IN ('BONUS','DEDUCTION')),
  amount INT NOT NULL CHECK (amount > 0),
  reason VARCHAR(200) NOT NULL,
  FOREIGN KEY (staff_id) REFERENCES staff(id) ON DELETE CASCADE
);
ALTER TABLE payslips
  ADD bonus INT NOT NULL DEFAULT 0,
  ADD deduction INT NOT NULL DEFAULT 0;
