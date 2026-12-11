import type { AttendanceStatus } from "@/lib/api/types";

/**
 * Which actions the Team attendance page offers for one day. This only decides what is shown; the Attendance service
 * checks permissions and scope again on every request. Nobody acts on their own day, and when the caller's own id is
 * unknown nothing is offered.
 */
export function recordActions(
  record: { employeeRef: string; status: AttendanceStatus },
  ownEmployeeId: string | null,
  permissions: readonly string[],
): { finalize: boolean; override: boolean } {
  const other = ownEmployeeId !== null && record.employeeRef !== ownEmployeeId;
  const mayFinalize = permissions.includes("attendance.finalize.all") || permissions.includes("attendance.finalize.team");
  return {
    finalize: other && record.status === "DRAFT" && mayFinalize,
    override: other && record.status === "FINALIZED" && permissions.includes("attendance.override.all"),
  };
}

export function canViewTeamAttendance(permissions: readonly string[]): boolean {
  return permissions.includes("attendance.read.all") || permissions.includes("attendance.read.team");
}
