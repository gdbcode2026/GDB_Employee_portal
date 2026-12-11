import { describe, expect, it } from "vitest";
import { DECISION_KINDS, describeTimeChange, escalationLabel, excludeOwn, isDecisionKind, parseDecision } from "./approvals";

describe("excludeOwn", () => {
  const items = [
    { employeeRef: "me", id: 1 },
    { employeeRef: "other", id: 2 },
  ];

  it("removes the caller's own requests", () => {
    expect(excludeOwn(items, "me")).toEqual([{ employeeRef: "other", id: 2 }]);
  });

  it("shows nothing when the caller's own id is unknown", () => {
    expect(excludeOwn(items, null)).toEqual([]);
  });
});

describe("escalationLabel", () => {
  it("explains each escalation reason in plain English", () => {
    expect(escalationLabel("NO_DIRECT_MANAGER")).toBe("No direct manager");
    expect(escalationLabel("AWAITING_PEER_APPROVER")).toMatch(/another HR approver/);
    expect(escalationLabel("AWAITING_ANOTHER_SUPER_ADMIN")).toMatch(/another Super Admin/);
    expect(escalationLabel("NONE")).toBe("");
  });
});

describe("describeTimeChange", () => {
  const short = (value: string) => value.slice(11, 16);

  it("shows the old and new time", () => {
    expect(describeTimeChange("2027-01-01T09:00:00Z", "2027-01-01T08:00:00Z", short)).toBe("09:00 → 08:00");
  });

  it("says a time that is not being changed is unchanged", () => {
    expect(describeTimeChange("2027-01-01T18:00:00Z", null, short)).toBe("18:00 (unchanged)");
  });

  it("handles a day that had no time before", () => {
    expect(describeTimeChange(null, "2027-01-01T18:00:00Z", short)).toBe("none → 18:00");
  });
});

describe("decisions", () => {
  it("only accepts APPROVED and REJECTED", () => {
    expect(parseDecision("APPROVED")).toBe("APPROVED");
    expect(parseDecision("REJECTED")).toBe("REJECTED");
    expect(parseDecision("CANCELLED")).toBeNull();
    expect(parseDecision("")).toBeNull();
  });

  it("only accepts known decision kinds", () => {
    expect(isDecisionKind("leave")).toBe(true);
    expect(isDecisionKind("wfh")).toBe(true);
    expect(isDecisionKind("regularization")).toBe(true);
    expect(isDecisionKind("__proto__")).toBe(false);
    expect(isDecisionKind("../x")).toBe(false);
  });

  it("builds the decision path for each kind", () => {
    expect(DECISION_KINDS.leave.path("abc")).toBe("/api/v1/leave/requests/abc/decisions");
    expect(DECISION_KINDS.regularization.path("abc")).toBe("/api/v1/attendance/regularizations/abc/decisions");
    expect(DECISION_KINDS.wfh.path("abc")).toBe("/api/v1/attendance/wfh-requests/abc/decisions");
    expect(DECISION_KINDS.correction.path("abc")).toBe("/api/v1/attendance/corrections/abc/decisions");
  });
});
