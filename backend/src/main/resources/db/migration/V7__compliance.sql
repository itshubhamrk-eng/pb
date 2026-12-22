-- Rates and limits change and differ by state: they are settings, to be confirmed with an accountant.
ALTER TABLE settings
  ADD pf_rate DECIMAL(5,2) NOT NULL DEFAULT 12.00,
  ADD pf_ceiling INT NOT NULL DEFAULT 15000,
  ADD esi_rate DECIMAL(5,2) NOT NULL DEFAULT 0.75,
  ADD esi_employer_rate DECIMAL(5,2) NOT NULL DEFAULT 3.25,
  ADD esi_ceiling INT NOT NULL DEFAULT 21000,
  ADD pt_amount INT NOT NULL DEFAULT 0,
  ADD pt_above INT NOT NULL DEFAULT 0;
-- PF and ESI are deducted only for people marked here.
ALTER TABLE staff
  ADD pf BOOLEAN NOT NULL DEFAULT FALSE,
  ADD esi BOOLEAN NOT NULL DEFAULT FALSE,
  ADD uan VARCHAR(12) NOT NULL DEFAULT '',
  ADD esi_number VARCHAR(17) NOT NULL DEFAULT '',
  ADD bank_account VARCHAR(18) NOT NULL DEFAULT '',
  ADD ifsc VARCHAR(11) NOT NULL DEFAULT '',
  ADD upi VARCHAR(60) NOT NULL DEFAULT '';
ALTER TABLE payslips
  ADD pf INT NOT NULL DEFAULT 0,
  ADD esi INT NOT NULL DEFAULT 0,
  ADD pt INT NOT NULL DEFAULT 0,
  ADD employer_pf INT NOT NULL DEFAULT 0,
  ADD employer_esi INT NOT NULL DEFAULT 0;
