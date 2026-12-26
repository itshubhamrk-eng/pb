-- Every business row belongs to a tenant. Children point at their parents together with the tenant, so the database
-- itself refuses a row that mixes two businesses.

-- V8 made a tenant only when there were logins. Records without any login need one too. The settings row does not count,
-- because V1 puts it into every new installation, and history without a business may stay without one.
INSERT INTO tenants (name, web_login, created_at)
  SELECT 'My business', TRUE, UTC_TIMESTAMP() FROM DUAL
  WHERE NOT EXISTS (SELECT 1 FROM tenants) AND (EXISTS (SELECT 1 FROM staff) OR EXISTS (SELECT 1 FROM shift)
    OR EXISTS (SELECT 1 FROM branch) OR EXISTS (SELECT 1 FROM holiday));

-- Parents first: their (tenant_id, id) key is what the children refer to.
ALTER TABLE shift ADD tenant_id BIGINT AFTER id;
UPDATE shift SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE shift
  MODIFY tenant_id BIGINT NOT NULL,
  DROP INDEX name,
  ADD UNIQUE KEY tenant_row (tenant_id, id),
  ADD UNIQUE KEY tenant_name (tenant_id, name),
  ADD CONSTRAINT shift_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE branch ADD tenant_id BIGINT AFTER id;
UPDATE branch SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE branch
  MODIFY tenant_id BIGINT NOT NULL,
  DROP INDEX name,
  ADD UNIQUE KEY tenant_row (tenant_id, id),
  ADD UNIQUE KEY tenant_name (tenant_id, name),
  ADD CONSTRAINT branch_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

-- Removing a shift no longer clears it from staff by itself: SET NULL would clear tenant_id as well. The app does it.
ALTER TABLE staff DROP FOREIGN KEY staff_ibfk_1, DROP FOREIGN KEY staff_branch;
ALTER TABLE staff ADD tenant_id BIGINT AFTER id;
UPDATE staff SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE staff
  MODIFY tenant_id BIGINT NOT NULL,
  DROP INDEX shift_id,
  DROP INDEX staff_branch,
  ADD UNIQUE KEY tenant_row (tenant_id, id),
  ADD INDEX tenant_shift (tenant_id, shift_id),
  ADD INDEX tenant_branch (tenant_id, branch_id),
  ADD CONSTRAINT staff_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  ADD CONSTRAINT staff_shift FOREIGN KEY (tenant_id, shift_id) REFERENCES shift(tenant_id, id),
  ADD CONSTRAINT staff_in_branch FOREIGN KEY (tenant_id, branch_id) REFERENCES branch(tenant_id, id);

ALTER TABLE attendance DROP FOREIGN KEY attendance_ibfk_1;
ALTER TABLE attendance ADD tenant_id BIGINT FIRST;
UPDATE attendance SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE attendance
  MODIFY tenant_id BIGINT NOT NULL,
  DROP PRIMARY KEY,
  ADD PRIMARY KEY (tenant_id, staff_id, work_date),
  ADD CONSTRAINT attendance_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  ADD CONSTRAINT attendance_staff FOREIGN KEY (tenant_id, staff_id) REFERENCES staff(tenant_id, id) ON DELETE CASCADE;

ALTER TABLE payslips DROP FOREIGN KEY payslips_ibfk_1;
ALTER TABLE payslips ADD tenant_id BIGINT FIRST;
UPDATE payslips SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE payslips
  MODIFY tenant_id BIGINT NOT NULL,
  DROP PRIMARY KEY,
  ADD PRIMARY KEY (tenant_id, staff_id, pay_month),
  ADD CONSTRAINT payslips_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  ADD CONSTRAINT payslips_staff FOREIGN KEY (tenant_id, staff_id) REFERENCES staff(tenant_id, id) ON DELETE CASCADE;

ALTER TABLE salary_revision DROP FOREIGN KEY salary_revision_ibfk_1;
ALTER TABLE salary_revision ADD tenant_id BIGINT AFTER id;
UPDATE salary_revision SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE salary_revision
  MODIFY tenant_id BIGINT NOT NULL,
  DROP INDEX staff_id,
  ADD UNIQUE KEY tenant_row (tenant_id, id),
  ADD UNIQUE KEY tenant_staff (tenant_id, staff_id, effective_month),
  ADD CONSTRAINT salary_revision_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  ADD CONSTRAINT salary_revision_staff FOREIGN KEY (tenant_id, staff_id) REFERENCES staff(tenant_id, id) ON DELETE CASCADE;

ALTER TABLE punch DROP FOREIGN KEY punch_ibfk_1;
ALTER TABLE punch ADD tenant_id BIGINT AFTER id;
UPDATE punch SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE punch
  MODIFY tenant_id BIGINT NOT NULL,
  DROP INDEX staff_id,
  ADD UNIQUE KEY tenant_row (tenant_id, id),
  ADD INDEX tenant_staff (tenant_id, staff_id),
  ADD CONSTRAINT punch_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  ADD CONSTRAINT punch_staff FOREIGN KEY (tenant_id, staff_id) REFERENCES staff(tenant_id, id) ON DELETE CASCADE;

ALTER TABLE advances DROP FOREIGN KEY advances_ibfk_1;
ALTER TABLE advances ADD tenant_id BIGINT AFTER id;
UPDATE advances SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE advances
  MODIFY tenant_id BIGINT NOT NULL,
  DROP INDEX staff_id,
  ADD UNIQUE KEY tenant_row (tenant_id, id),
  ADD INDEX tenant_staff (tenant_id, staff_id),
  ADD CONSTRAINT advances_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  ADD CONSTRAINT advances_staff FOREIGN KEY (tenant_id, staff_id) REFERENCES staff(tenant_id, id) ON DELETE CASCADE;

ALTER TABLE adjustment DROP FOREIGN KEY adjustment_ibfk_1;
ALTER TABLE adjustment ADD tenant_id BIGINT AFTER id;
UPDATE adjustment SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE adjustment
  MODIFY tenant_id BIGINT NOT NULL,
  DROP INDEX staff_id,
  ADD UNIQUE KEY tenant_row (tenant_id, id),
  ADD INDEX tenant_staff (tenant_id, staff_id),
  ADD CONSTRAINT adjustment_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  ADD CONSTRAINT adjustment_staff FOREIGN KEY (tenant_id, staff_id) REFERENCES staff(tenant_id, id) ON DELETE CASCADE;

ALTER TABLE leave_request DROP FOREIGN KEY leave_request_ibfk_1;
ALTER TABLE leave_request ADD tenant_id BIGINT AFTER id;
UPDATE leave_request SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE leave_request
  MODIFY tenant_id BIGINT NOT NULL,
  MODIFY decided_by VARCHAR(60),
  DROP INDEX staff_id,
  ADD UNIQUE KEY tenant_row (tenant_id, id),
  ADD INDEX tenant_staff (tenant_id, staff_id),
  ADD CONSTRAINT leave_request_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  ADD CONSTRAINT leave_request_staff FOREIGN KEY (tenant_id, staff_id) REFERENCES staff(tenant_id, id) ON DELETE CASCADE;

ALTER TABLE notice DROP FOREIGN KEY notice_ibfk_1;
ALTER TABLE notice ADD tenant_id BIGINT AFTER id;
UPDATE notice SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE notice
  MODIFY tenant_id BIGINT NOT NULL,
  DROP INDEX staff_id,
  ADD UNIQUE KEY tenant_row (tenant_id, id),
  ADD INDEX tenant_staff (tenant_id, staff_id),
  ADD CONSTRAINT notice_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  ADD CONSTRAINT notice_staff FOREIGN KEY (tenant_id, staff_id) REFERENCES staff(tenant_id, id) ON DELETE CASCADE;

ALTER TABLE holiday ADD tenant_id BIGINT FIRST;
UPDATE holiday SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE holiday
  MODIFY tenant_id BIGINT NOT NULL,
  DROP PRIMARY KEY,
  ADD PRIMARY KEY (tenant_id, day),
  ADD CONSTRAINT holiday_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

-- One row per tenant, created with the defaults when first read.
ALTER TABLE settings ADD tenant_id BIGINT FIRST;
UPDATE settings SET tenant_id = (SELECT id FROM tenants WHERE web_login);
DELETE FROM settings WHERE tenant_id IS NULL;
ALTER TABLE settings
  MODIFY tenant_id BIGINT NOT NULL,
  DROP PRIMARY KEY,
  DROP COLUMN id,
  ADD PRIMARY KEY (tenant_id),
  ADD CONSTRAINT settings_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

-- Platform events have no tenant. user_id has no foreign key, so the history outlives the login. username is a name now.
ALTER TABLE audit_log
  ADD tenant_id BIGINT AFTER id,
  ADD user_id BIGINT AFTER at,
  MODIFY username VARCHAR(60) NOT NULL;
UPDATE audit_log SET tenant_id = (SELECT id FROM tenants WHERE web_login);
ALTER TABLE audit_log
  ADD INDEX tenant_row (tenant_id, id),
  ADD CONSTRAINT audit_log_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

-- The two foreign keys V8 could not make composite yet.
ALTER TABLE memberships DROP FOREIGN KEY memberships_ibfk_3;
ALTER TABLE memberships
  DROP INDEX staff_id,
  ADD CONSTRAINT memberships_staff FOREIGN KEY (tenant_id, staff_id) REFERENCES staff(tenant_id, id) ON DELETE CASCADE;
ALTER TABLE membership_branches DROP FOREIGN KEY membership_branches_ibfk_2;
ALTER TABLE membership_branches
  DROP INDEX branch_id,
  ADD INDEX tenant_branch (tenant_id, branch_id),
  ADD CONSTRAINT membership_branches_branch FOREIGN KEY (tenant_id, branch_id) REFERENCES branch(tenant_id, id) ON DELETE CASCADE;
