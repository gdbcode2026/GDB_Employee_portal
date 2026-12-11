-- Phase C: auditable corrections of FINALIZED attendance.
-- A finalized day is never edited in place by a regularization any more. A correction is a separate request that
-- keeps the original values for good, records who asked and who decided, and only then updates the day.
-- Additive: one new table. No existing row is touched.
CREATE TABLE attendance_corrections (
  id UUID PRIMARY KEY,
  attendance_id UUID NOT NULL REFERENCES attendance_records(id),
  employee_ref UUID NOT NULL,
  work_date DATE NOT NULL,
  original_check_in_at TIMESTAMPTZ,
  original_check_out_at TIMESTAMPTZ,
  proposed_check_in_at TIMESTAMPTZ,
  proposed_check_out_at TIMESTAMPTZ,
  reason VARCHAR(500) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'SUBMITTED',
  requested_by VARCHAR(128),
  decided_by VARCHAR(128),
  decided_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by VARCHAR(128),
  version BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT ck_attendance_corrections_status CHECK (status IN ('SUBMITTED', 'APPROVED', 'REJECTED')),
  CONSTRAINT ck_attendance_corrections_has_proposal CHECK (proposed_check_in_at IS NOT NULL OR proposed_check_out_at IS NOT NULL)
);

CREATE INDEX ix_attendance_corrections_employee_ref ON attendance_corrections (employee_ref);
CREATE INDEX ix_attendance_corrections_status ON attendance_corrections (status);

-- Only one correction can wait for a decision per attendance day.
CREATE UNIQUE INDEX uq_attendance_corrections_one_pending ON attendance_corrections (attendance_id) WHERE status = 'SUBMITTED';

-- The ledger is append-only: the original and proposed values, the reason and the requester can never change,
-- a decided correction can never change, and nothing can be deleted - not even by a direct database update.
CREATE FUNCTION attendance_corrections_guard() RETURNS trigger AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'Attendance corrections are an audit record and cannot be deleted';
  END IF;
  IF NEW.id <> OLD.id OR NEW.attendance_id <> OLD.attendance_id OR NEW.employee_ref <> OLD.employee_ref
     OR NEW.work_date <> OLD.work_date OR NEW.reason <> OLD.reason OR NEW.created_at <> OLD.created_at
     OR NEW.requested_by IS DISTINCT FROM OLD.requested_by
     OR NEW.original_check_in_at IS DISTINCT FROM OLD.original_check_in_at
     OR NEW.original_check_out_at IS DISTINCT FROM OLD.original_check_out_at
     OR NEW.proposed_check_in_at IS DISTINCT FROM OLD.proposed_check_in_at
     OR NEW.proposed_check_out_at IS DISTINCT FROM OLD.proposed_check_out_at THEN
    RAISE EXCEPTION 'Attendance correction values cannot be changed after submission';
  END IF;
  IF OLD.status <> 'SUBMITTED' THEN
    RAISE EXCEPTION 'A decided attendance correction cannot be changed';
  END IF;
  RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_attendance_corrections_guard
  BEFORE UPDATE OR DELETE ON attendance_corrections
  FOR EACH ROW EXECUTE FUNCTION attendance_corrections_guard();
