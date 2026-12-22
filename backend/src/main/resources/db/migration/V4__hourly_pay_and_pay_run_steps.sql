ALTER TABLE staff DROP CHECK staff_chk_1,
  ADD CONSTRAINT staff_pay_type CHECK (pay_type IN ('monthly','daily','hourly'));
ALTER TABLE salary_revision DROP CHECK salary_revision_chk_1,
  ADD CONSTRAINT salary_revision_pay_type CHECK (pay_type IN ('monthly','daily','hourly'));
-- A payslip row exists once a month is finalised. Payslips from before this change were all paid.
ALTER TABLE payslips
  ADD status VARCHAR(10) NOT NULL DEFAULT 'PAID' CHECK (status IN ('FINALISED','PAID')),
  ADD paid_on DATE,
  ADD worked_minutes INT NOT NULL DEFAULT 0;
