-- Phase D: Super Admin exceptional override, and a database guard on finalized attendance.
-- Additive: one new column (default FALSE) and triggers. No existing row is changed.
ALTER TABLE attendance_corrections ADD COLUMN exceptional_override BOOLEAN NOT NULL DEFAULT FALSE;

-- The new flag is as immutable as the rest of the ledger.
CREATE FUNCTION attendance_corrections_override_guard() RETURNS trigger AS $$
BEGIN
  IF NEW.exceptional_override <> OLD.exceptional_override THEN
    RAISE EXCEPTION 'Attendance correction values cannot be changed after submission';
  END IF;
  RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_attendance_corrections_override_guard
  BEFORE UPDATE ON attendance_corrections
  FOR EACH ROW EXECUTE FUNCTION attendance_corrections_override_guard();

-- A finalized day can never be deleted.
CREATE FUNCTION attendance_records_no_delete_finalized() RETURNS trigger AS $$
BEGIN
  IF OLD.status = 'FINALIZED' THEN
    RAISE EXCEPTION 'A finalized attendance record cannot be deleted';
  END IF;
  RETURN OLD;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_attendance_records_no_delete
  BEFORE DELETE ON attendance_records
  FOR EACH ROW EXECUTE FUNCTION attendance_records_no_delete_finalized();

-- A finalized day only changes when the same transaction records an approved correction (or override) that holds
-- the old values and produces the new ones. Checked at commit, so the order of the two writes does not matter.
CREATE FUNCTION attendance_records_finalized_needs_correction() RETURNS trigger AS $$
BEGIN
  IF OLD.status <> 'FINALIZED' THEN
    RETURN NULL;
  END IF;
  IF NEW.status <> OLD.status OR NEW.employee_ref <> OLD.employee_ref OR NEW.work_date <> OLD.work_date THEN
    RAISE EXCEPTION 'A finalized attendance record cannot be changed directly';
  END IF;
  IF NEW.check_in_at IS NOT DISTINCT FROM OLD.check_in_at AND NEW.check_out_at IS NOT DISTINCT FROM OLD.check_out_at THEN
    RETURN NULL;
  END IF;
  IF NOT EXISTS (
    SELECT 1 FROM attendance_corrections c
    WHERE c.attendance_id = NEW.id AND c.status = 'APPROVED' AND c.decided_at = NEW.updated_at
      AND c.original_check_in_at IS NOT DISTINCT FROM OLD.check_in_at
      AND c.original_check_out_at IS NOT DISTINCT FROM OLD.check_out_at
      AND NEW.check_in_at IS NOT DISTINCT FROM COALESCE(c.proposed_check_in_at, OLD.check_in_at)
      AND NEW.check_out_at IS NOT DISTINCT FROM COALESCE(c.proposed_check_out_at, OLD.check_out_at)
  ) THEN
    RAISE EXCEPTION 'A finalized attendance record can only be changed by an approved correction';
  END IF;
  RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_attendance_records_finalized_guard
  AFTER UPDATE ON attendance_records
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION attendance_records_finalized_needs_correction();
