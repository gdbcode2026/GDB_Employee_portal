import type { LeaveEscalationStatus } from "@/lib/api/types";

/**
 * The Approvals page lists what other people are waiting on. The API can also return the caller's own pending
 * requests (a manager sees their own WFH request next to the team's), and nobody may decide their own, so those are
 * left out. When the caller's own id is unknown nothing is shown rather than risk offering a self-approval.
 */
export function excludeOwn<T extends { employeeRef: string }>(items: T[], ownEmployeeId: string | null): T[] {
  return ownEmployeeId ? items.filter((item) => item.employeeRef !== ownEmployeeId) : [];
}

/** Plain-English reason shown in the Needs escalation list. */
export function escalationLabel(status: LeaveEscalationStatus): string {
  switch (status) {
    case "NO_DIRECT_MANAGER":
      return "No direct manager";
    case "AWAITING_PEER_APPROVER":
      return "Needs another HR approver or a Super Admin";
    case "AWAITING_ANOTHER_SUPER_ADMIN":
      return "Needs another Super Admin";
    default:
      return "";
  }
}

/**
 * "old to new" for one corrected time. A time the correction leaves out (or does not alter) stays as it was.
 */
export function describeTimeChange(original: string | null, proposed: string | null, format: (value: string) => string): string {
  const before = original ? format(original) : "none";
  return proposed && proposed !== original ? `${before} → ${format(proposed)}` : `${before} (unchanged)`;
}

/** One decision kind per approval type: where its decision is posted, and what to tell the user afterwards. */
export const DECISION_KINDS = {
  leave: { path: (id: string) => `/api/v1/leave/requests/${id}/decisions`, noun: "Leave request" },
  regularization: { path: (id: string) => `/api/v1/attendance/regularizations/${id}/decisions`, noun: "Regularization" },
  wfh: { path: (id: string) => `/api/v1/attendance/wfh-requests/${id}/decisions`, noun: "Work-from-home request" },
  correction: { path: (id: string) => `/api/v1/attendance/corrections/${id}/decisions`, noun: "Attendance correction" },
} as const;

export type DecisionKind = keyof typeof DECISION_KINDS;

export function isDecisionKind(value: string): value is DecisionKind {
  return Object.prototype.hasOwnProperty.call(DECISION_KINDS, value);
}

/** Only the two valid decisions are ever sent; anything else from a tampered form is refused before any request. */
export function parseDecision(value: string): "APPROVED" | "REJECTED" | null {
  return value === "APPROVED" || value === "REJECTED" ? value : null;
}
