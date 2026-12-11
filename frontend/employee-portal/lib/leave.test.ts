import { describe, expect, it } from "vitest";
import type { LeaveBalance, RegularizationRequest } from "@/lib/api/types";
import {
  balanceLabel,
  canCancelLeave,
  countEmployeesWithBalances,
  dayPartLabel,
  halfDayDateError,
  ownRegularizations,
  parseDayPart,
  sortBalances,
} from "./leave";

const balance = (employeeRef: string, leaveTypeId: string, periodYear: number): LeaveBalance => ({
  id: `${employeeRef}-${leaveTypeId}-${periodYear}`, employeeRef, leaveTypeId, periodYear, allocated: 10, used: 0, reserved: 0, available: 10,
});
const regularization = (id: string, employeeRef: string): RegularizationRequest => ({
  id, employeeRef, workDate: "2026-12-01", requestedCheckInAt: null, requestedCheckOutAt: null, reason: "r", status: "SUBMITTED", decidedBy: null, decidedAt: null,
});

describe("leave page helpers", () => {
  it("offers Cancel for SUBMITTED requests only (Leave Service never sends PENDING)", () => {
    expect(canCancelLeave("SUBMITTED")).toBe(true);
    expect(canCancelLeave("APPROVED")).toBe(false);
    expect(canCancelLeave("REJECTED")).toBe(false);
    expect(canCancelLeave("CANCELLED")).toBe(false);
  });

  it("puts the year in the balance label so two years never look identical", () => {
    expect(balanceLabel("Annual Leave", 2026)).toBe("Annual Leave 2026");
    expect(balanceLabel("Annual Leave", 2027)).not.toBe(balanceLabel("Annual Leave", 2026));
    expect(balanceLabel(undefined, 2027)).toBe("Leave balance 2027");
  });

  it("sorts newest year first, then by type name", () => {
    const names = new Map([["a", "Annual"], ["s", "Sick"]]);
    const sorted = sortBalances([balance("e", "s", 2026), balance("e", "a", 2026), balance("e", "s", 2027), balance("e", "a", 2027)], names);
    expect(sorted.map((b) => `${b.periodYear}-${names.get(b.leaveTypeId)}`)).toEqual(["2027-Annual", "2027-Sick", "2026-Annual", "2026-Sick"]);
  });

  it("counts people, not balance rows", () => {
    const rows = [balance("eve", "a", 2027), balance("eve", "s", 2027), balance("mia", "a", 2027), balance("hana", "a", 2027), balance("sam", "a", 2027)];
    expect(rows.length).toBe(5);
    expect(countEmployeesWithBalances(rows)).toBe(4);
    expect(countEmployeesWithBalances([])).toBe(0);
  });

  it("keeps only the signed-in employee's own regularizations", () => {
    const items = [regularization("1", "mia"), regularization("2", "eve"), regularization("3", "mia")];
    expect(ownRegularizations(items, "mia").map((i) => i.id)).toEqual(["1", "3"]);
    expect(ownRegularizations(items, null)).toEqual([]);
  });
});

describe("half-day helpers", () => {
  it("labels half days in plain English and says nothing for a whole day", () => {
    expect(dayPartLabel("MORNING")).toBe("Morning only");
    expect(dayPartLabel("AFTERNOON")).toBe("Afternoon only");
    expect(dayPartLabel("FULL")).toBe("");
    expect(dayPartLabel(undefined)).toBe("");
  });

  it("allows a half day only on a single date", () => {
    expect(halfDayDateError("MORNING", "2027-03-01", "2027-03-01")).toBeNull();
    expect(halfDayDateError("AFTERNOON", "2027-03-01", "2027-03-02")).toMatch(/single date/);
    expect(halfDayDateError("FULL", "2027-03-01", "2027-03-05")).toBeNull();
  });

  it("treats anything that is not a half day as a whole day", () => {
    expect(parseDayPart("MORNING")).toBe("MORNING");
    expect(parseDayPart("AFTERNOON")).toBe("AFTERNOON");
    expect(parseDayPart("")).toBe("FULL");
    expect(parseDayPart("EVENING")).toBe("FULL");
  });
});
