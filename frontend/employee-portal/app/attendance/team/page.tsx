import { apiClient, ApiError } from "@/lib/api/client";
import type { AttendanceRecord, EmployeeResponse, EmployeeSummary, PageResponse } from "@/lib/api/types";
import { getCurrentSession } from "@/lib/auth/session";
import { canViewTeamAttendance, recordActions } from "@/lib/team-attendance";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { EmptyState } from "@/components/EmptyState";
import { StatusBadge } from "@/components/StatusBadge";
import { Pagination } from "@/components/Pagination";
import { formatDate, formatTime } from "@/lib/format";
import { FinalizeButton, OverrideForm } from "./RecordActions";
import { EmployeeFilter } from "./EmployeeFilter";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try {
    return await promise;
  } catch {
    return null;
  }
}

export default async function TeamAttendancePage({
  searchParams,
}: {
  searchParams: Promise<{ page?: string; employeeId?: string }>;
}) {
  const { page: pageParam, employeeId } = await searchParams;
  const page = Number.parseInt(pageParam ?? "0", 10) || 0;

  const session = await getCurrentSession();
  const permissions = session?.permissions ?? [];

  let records: PageResponse<AttendanceRecord> | null = null;
  if (session && canViewTeamAttendance(permissions)) {
    try {
      const employeeFilter = employeeId ? `&employeeId=${employeeId}` : "";
      records = await apiClient.get<PageResponse<AttendanceRecord>>(
        `/api/v1/attendance?page=${page}&size=20&sort=workDate,desc${employeeFilter}`,
      );
    } catch (error) {
      if (!(error instanceof ApiError && (error.status === 401 || error.status === 403))) {
        throw error;
      }
    }
  }

  if (!session) {
    return (
      <section aria-labelledby="team-attendance-heading">
        <PageHeader title="Team attendance" />
        <AuthRequiredNotice />
      </section>
    );
  }
  if (!records) {
    return (
      <section aria-labelledby="team-attendance-heading">
        <PageHeader title="Team attendance" />
        <div className="card">
          <EmptyState message="Your account cannot view other people's attendance." icon="attendance" />
        </div>
      </section>
    );
  }

  const me = await safe(apiClient.get<EmployeeResponse>("/api/v1/employees/me"));
  const roster = await safe(apiClient.get<PageResponse<EmployeeSummary>>("/api/v1/employees?size=200"));
  const personName = new Map(
    (roster?.items ?? []).map((employee) => [employee.id, `${employee.firstName} ${employee.lastName}`] as const),
  );
  const who = (employeeRef: string) => personName.get(employeeRef) ?? `Employee ${employeeRef.slice(0, 8)}`;

  return (
    <section aria-labelledby="team-attendance-heading">
      <PageHeader
        title="Team attendance"
        description="Finalized days are never edited directly. You can never finalize or override your own day."
      />
      <EmployeeFilter
        employees={(roster?.items ?? []).map((e) => ({ id: e.id, name: `${e.firstName} ${e.lastName}` }))}
      />
      <div className="card">
        {records.items.length === 0 ? (
          <EmptyState message="No attendance records to show." icon="attendance" />
        ) : (
          <>
            <table className="data-table">
              <thead>
                <tr>
                  <th>Employee</th>
                  <th>Date</th>
                  <th>Check-in</th>
                  <th>Check-out</th>
                  <th>Status</th>
                  <th />
                </tr>
              </thead>
              <tbody>
                {records.items.map((record) => {
                  const actions = recordActions(record, me?.id ?? null, permissions);
                  return (
                    <tr key={record.id}>
                      <td>{who(record.employeeRef)}</td>
                      <td>{formatDate(record.workDate)}</td>
                      <td>{formatTime(record.checkInAt)}</td>
                      <td>{formatTime(record.checkOutAt)}</td>
                      <td>
                        <StatusBadge status={record.status} />
                      </td>
                      <td>
                        {actions.finalize && <FinalizeButton id={record.id} />}
                        {actions.override && <OverrideForm id={record.id} />}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
            <Pagination
              basePath="/attendance/team"
              currentPage={records.page.number}
              pageSize={records.page.size}
              total={records.page.total}
            />
          </>
        )}
      </div>
    </section>
  );
}
