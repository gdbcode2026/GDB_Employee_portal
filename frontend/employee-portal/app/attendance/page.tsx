import { apiClient, ApiError } from "@/lib/api/client";
import type { AttendanceCorrection, AttendanceRecord, EmployeeResponse, PageResponse, RegularizationRequest } from "@/lib/api/types";
import { ownRegularizations } from "@/lib/leave";
import { describeTimeChange } from "@/lib/approvals";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { EmptyState } from "@/components/EmptyState";
import { StatusBadge } from "@/components/StatusBadge";
import { CheckInOutActions } from "@/components/CheckInOutActions";
import { Pagination } from "@/components/Pagination";
import { formatDate, formatTime } from "@/lib/format";
import { RegularizationForm } from "./RegularizationForm";
import { CorrectionForm } from "./CorrectionForm";
import Link from "next/link";
import { getCurrentSession } from "@/lib/auth/session";
import { canViewTeamAttendance } from "@/lib/team-attendance";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try {
    return await promise;
  } catch {
    return null;
  }
}

export default async function AttendancePage({
  searchParams,
}: {
  searchParams: Promise<{ page?: string }>;
}) {
  const { page: pageParam } = await searchParams;
  const page = Number.parseInt(pageParam ?? "0", 10) || 0;

  let attendance: PageResponse<AttendanceRecord>;
  try {
    attendance = await apiClient.get<PageResponse<AttendanceRecord>>(
      `/api/v1/attendance/me?page=${page}&size=15&sort=workDate,desc`,
    );
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section aria-labelledby="attendance-heading">
          <PageHeader title="Attendance" />
          <AuthRequiredNotice />
        </section>
      );
    }
    throw error;
  }

  // The API also returns the team's requests to a manager; this page is personal, so ask for (and keep) only the
  // signed-in employee's own.
  const me = await safe(apiClient.get<EmployeeResponse>("/api/v1/employees/me"));
  const regularizationsResult = me
    ? await safe(
        apiClient.get<PageResponse<RegularizationRequest>>(`/api/v1/attendance/regularizations?employeeId=${me.id}&size=10`),
      )
    : null;
  const regularizations = regularizationsResult
    ? { ...regularizationsResult, items: ownRegularizations(regularizationsResult.items, me?.id ?? null) }
    : null;

  // As above: a manager also receives the team's corrections, so keep only the signed-in employee's own.
  const correctionsResult = me
    ? await safe(apiClient.get<PageResponse<AttendanceCorrection>>(`/api/v1/attendance/corrections?employeeId=${me.id}&size=10`))
    : null;
  const corrections = (correctionsResult?.items ?? []).filter((item) => item.employeeRef === me?.id);

  const session = await safe(getCurrentSession());
  const showTeamLink = canViewTeamAttendance(session?.permissions ?? []);

  const today = new Date().toLocaleDateString("en-CA");
  const todayRecord = attendance.items.find((record) => record.workDate === today) ?? null;
  const canCheckOut = Boolean(todayRecord?.checkInAt && !todayRecord?.checkOutAt);

  return (
    <section aria-labelledby="attendance-heading">
      <PageHeader
        title="Attendance"
        description="Track your daily check-ins and request corrections."
        actions={
          <>
            <Link href="/attendance/wfh" className="btn btn-primary btn-sm">Work from Home</Link>
            {showTeamLink && (
              <Link href="/attendance/team" className="btn btn-ghost btn-sm">Team Attendance</Link>
            )}
          </>
        }
      />

      <div className="card">
        <div className="card-header">
          <h2>Today</h2>
        </div>
        <div className="quick-actions">
          <CheckInOutActions canCheckOut={canCheckOut} />
        </div>
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Attendance history</h2>
        </div>
        {attendance.items.length === 0 ? (
          <EmptyState message="No attendance records yet." icon="attendance" />
        ) : (
          <>
            <table className="data-table">
              <thead>
                <tr>
                  <th>Date</th>
                  <th>Check-in</th>
                  <th>Check-out</th>
                  <th>Status</th>
                </tr>
              </thead>
              <tbody>
                {attendance.items.map((record) => (
                  <tr key={record.id}>
                    <td>{formatDate(record.workDate)}</td>
                    <td>{formatTime(record.checkInAt)}</td>
                    <td>{formatTime(record.checkOutAt)}</td>
                    <td>
                      <StatusBadge status={record.status} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            <Pagination
              basePath="/attendance"
              currentPage={attendance.page.number}
              pageSize={attendance.page.size}
              total={attendance.page.total}
            />
          </>
        )}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Regularization requests</h2>
        </div>
        {!regularizations || regularizations.items.length === 0 ? (
          <EmptyState message="No regularization requests submitted yet." icon="calendar" />
        ) : (
          <ul style={{ listStyle: "none", padding: 0, margin: 0 }}>
            {regularizations.items.map((request) => (
              <li key={request.id} className="list-row">
                <div className="list-row-main">
                  <div>
                    <div className="list-row-title">{formatDate(request.workDate)}</div>
                    <div className="list-row-sub">{request.reason}</div>
                  </div>
                </div>
                <div className="list-row-end">
                  <StatusBadge status={request.status} />
                </div>
              </li>
            ))}
          </ul>
        )}
        <h3 style={{ marginTop: "1.5rem" }}>Request a regularization</h3>
        <p className="muted">For a day that has not been finalized yet.</p>
        <RegularizationForm />
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Corrections to finalized days</h2>
        </div>
        <p className="muted">
          A finalized day is never edited directly. Ask for a correction; the original times are kept and someone else
          must approve it.
        </p>
        {corrections.length === 0 ? (
          <EmptyState message="No corrections requested." icon="calendar" />
        ) : (
          <ul style={{ listStyle: "none", padding: 0, margin: 0 }}>
            {corrections.map((correction) => (
              <li key={correction.id} className="list-row">
                <div className="list-row-main">
                  <div>
                    <div className="list-row-title">{formatDate(correction.workDate)}</div>
                    <div className="list-row-sub">
                      In {describeTimeChange(correction.originalCheckInAt, correction.proposedCheckInAt, formatTime)}, out{" "}
                      {describeTimeChange(correction.originalCheckOutAt, correction.proposedCheckOutAt, formatTime)}
                    </div>
                    <div className="list-row-sub">{correction.reason}</div>
                    {correction.exceptionalOverride && <div className="list-row-sub">Exceptional override by a Super Admin</div>}
                  </div>
                </div>
                <div className="list-row-end">
                  <StatusBadge status={correction.status} />
                </div>
              </li>
            ))}
          </ul>
        )}
        <h3 style={{ marginTop: "1.5rem" }}>Request a correction</h3>
        <CorrectionForm />
      </div>
    </section>
  );
}
