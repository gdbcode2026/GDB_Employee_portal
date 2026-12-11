-- Phase A (approvers and self-approval). Additive only: no existing row is changed or removed.
--
-- requester_tier      who submitted the request, taken from the caller's token roles at submission
--                     (STANDARD, HR or SUPER_ADMIN). NULL on requests that already exist: they are
--                     treated as STANDARD, which is exactly how they were handled before.
-- escalation_status   why a pending request cannot follow the normal route (see EscalationStatus).
--                     Existing requests default to NONE.
ALTER TABLE leave_requests ADD COLUMN requester_tier VARCHAR(16);
ALTER TABLE leave_requests ADD COLUMN escalation_status VARCHAR(32) NOT NULL DEFAULT 'NONE';

-- Serves the manual "Needs escalation" list.
CREATE INDEX ix_leave_requests_needs_escalation ON leave_requests (created_at)
  WHERE status = 'SUBMITTED' AND escalation_status <> 'NONE';
