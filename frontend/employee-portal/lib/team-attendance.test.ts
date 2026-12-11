import { describe, expect, it } from "vitest";
import { canViewTeamAttendance, recordActions } from "./team-attendance";

const draft = { employeeRef: "other", status: "DRAFT" as const };
const finalized = { employeeRef: "other", status: "FINALIZED" as const };

describe("recordActions", () => {
  it("offers finalize for a draft day to a team or organization-wide finalizer", () => {
    expect(recordActions(draft, "me", ["attendance.finalize.team"])).toEqual({ finalize: true, override: false });
    expect(recordActions(draft, "me", ["attendance.finalize.all"])).toEqual({ finalize: true, override: false });
    expect(recordActions(draft, "me", ["attendance.read.all"])).toEqual({ finalize: false, override: false });
  });

  it("offers an override only on a finalized day and only with the override permission", () => {
    expect(recordActions(finalized, "me", ["attendance.override.all"])).toEqual({ finalize: false, override: true });
    expect(recordActions(finalized, "me", ["attendance.finalize.all"])).toEqual({ finalize: false, override: false });
    expect(recordActions(draft, "me", ["attendance.override.all"])).toEqual({ finalize: false, override: false });
  });

  it("offers nothing on the caller's own day, or when the caller is unknown", () => {
    const all = ["attendance.finalize.all", "attendance.override.all"];
    expect(recordActions({ ...draft, employeeRef: "me" }, "me", all)).toEqual({ finalize: false, override: false });
    expect(recordActions({ ...finalized, employeeRef: "me" }, "me", all)).toEqual({ finalize: false, override: false });
    expect(recordActions(draft, null, all)).toEqual({ finalize: false, override: false });
  });
});

describe("canViewTeamAttendance", () => {
  it("needs team or organization-wide read", () => {
    expect(canViewTeamAttendance(["attendance.read.team"])).toBe(true);
    expect(canViewTeamAttendance(["attendance.read.all"])).toBe(true);
    expect(canViewTeamAttendance(["attendance.read.self"])).toBe(false);
  });
});
