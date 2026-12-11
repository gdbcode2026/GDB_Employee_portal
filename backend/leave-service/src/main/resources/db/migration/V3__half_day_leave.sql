-- Phase B: half-day leave. Every existing request is a full-day request and stays one.
-- Additive only: one new column with a default, plus a rule that a half day is a single date.
ALTER TABLE leave_requests ADD COLUMN day_part VARCHAR(16) NOT NULL DEFAULT 'FULL';

ALTER TABLE leave_requests ADD CONSTRAINT ck_leave_requests_day_part
  CHECK (day_part IN ('FULL', 'MORNING', 'AFTERNOON'));

ALTER TABLE leave_requests ADD CONSTRAINT ck_leave_requests_half_day_single_date
  CHECK (day_part = 'FULL' OR start_date = end_date);

-- Speeds up the overlap check made when a request is submitted or approved.
CREATE INDEX ix_leave_requests_overlap ON leave_requests (employee_ref, start_date, end_date)
  WHERE status IN ('SUBMITTED', 'APPROVED');
