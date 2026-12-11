import type { LeaveBalance, LeaveDayPart, LeaveRequestStatus, RegularizationRequest } from "@/lib/api/types";

/** Plain-English note shown beside the dates of a half-day request; nothing for a whole day. */
export function dayPartLabel(part: LeaveDayPart | null | undefined): string {
  if (part === "MORNING") return "Morning only";
  if (part === "AFTERNOON") return "Afternoon only";
  return "";
}

/**
 * Only the morning or afternoon half of a single date can be requested. Checked before sending so the person gets an
 * instant message; the server enforces the same rule.
 */
export function halfDayDateError(part: string, startDate: string, endDate: string): string | null {
  return part !== "FULL" && startDate !== endDate ? "A half day can only be requested for a single date." : null;
}

/** The value sent to the API: anything that is not a recognised half day is a whole day. */
export function parseDayPart(value: string): LeaveDayPart {
  return value === "MORNING" || value === "AFTERNOON" ? value : "FULL";
}

/** Leave Service calls a request that is waiting for a decision SUBMITTED (never PENDING); only these can be cancelled. */
export function canCancelLeave(status: LeaveRequestStatus): boolean {
  return status === "SUBMITTED";
}

/** Balances are per year, so the year is part of the label - otherwise 2026 and 2027 look like duplicates. */
export function balanceLabel(typeName: string | undefined, periodYear: number): string {
  return `${typeName ?? "Leave balance"} ${periodYear}`;
}

/** Newest year first, then by leave type name, so the current year's cards come first. */
export function sortBalances(balances: LeaveBalance[], typeNameById: Map<string, string>): LeaveBalance[] {
  return [...balances].sort(
    (a, b) =>
      b.periodYear - a.periodYear ||
      (typeNameById.get(a.leaveTypeId) ?? "").localeCompare(typeNameById.get(b.leaveTypeId) ?? ""),
  );
}

/** Number of different people who have a balance (one person can hold several balances, one per leave type). */
export function countEmployeesWithBalances(balances: LeaveBalance[]): number {
  return new Set(balances.map((balance) => balance.employeeRef)).size;
}

/**
 * The Attendance page is a personal page. For a manager the API also returns the team's requests, so keep only the
 * signed-in employee's own. When the caller's own id is unknown nothing is shown rather than someone else's data.
 */
export function ownRegularizations(items: RegularizationRequest[], ownEmployeeId: string | null): RegularizationRequest[] {
  return ownEmployeeId ? items.filter((item) => item.employeeRef === ownEmployeeId) : [];
}
