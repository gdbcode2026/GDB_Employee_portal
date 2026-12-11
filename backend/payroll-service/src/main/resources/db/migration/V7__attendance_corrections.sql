-- Phase C: Payroll records approved corrections of finalized attendance and flags the finalized runs they touch.
-- Nothing is recalculated and no run is changed: Finance reviews the flag and uses the existing adjustment run.
-- Additive: two new tables. No existing row is touched.
CREATE TABLE payroll_attendance_corrections (
  id UUID PRIMARY KEY,
  correction_ref UUID NOT NULL,
  source_event_id UUID NOT NULL,
  attendance_ref UUID NOT NULL,
  employee_ref UUID NOT NULL,
  work_date DATE NOT NULL,
  original_check_in_at TIMESTAMPTZ,
  original_check_out_at TIMESTAMPTZ,
  corrected_check_in_at TIMESTAMPTZ,
  corrected_check_out_at TIMESTAMPTZ,
  approved_by VARCHAR(128),
  approved_at TIMESTAMPTZ,
  received_at TIMESTAMPTZ NOT NULL,
  -- one row per correction, however many times the event is delivered
  CONSTRAINT uq_payroll_attendance_corrections_ref UNIQUE (correction_ref)
);

CREATE INDEX ix_payroll_attendance_corrections_employee_date ON payroll_attendance_corrections (employee_ref, work_date);

CREATE TABLE payroll_correction_run_flags (
  id UUID PRIMARY KEY,
  correction_id UUID NOT NULL REFERENCES payroll_attendance_corrections(id),
  run_id UUID NOT NULL REFERENCES payroll_runs(id),
  flagged_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT uq_payroll_correction_run_flags UNIQUE (correction_id, run_id)
);

CREATE INDEX ix_payroll_correction_run_flags_run ON payroll_correction_run_flags (run_id);
