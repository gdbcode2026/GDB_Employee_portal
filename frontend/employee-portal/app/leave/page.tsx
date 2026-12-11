import { apiClient, ApiError } from "@/lib/api/client";
import { EmployeeOptionsProvider, EmployeeSelect } from "@/components/EmployeePicker";
import { loadEmployeeOptions } from "@/lib/employees";
import type { LeaveBalance, LeaveRequest, LeaveType, PageResponse } from "@/lib/api/types";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { StatCard } from "@/components/StatCard";
import { StatusBadge } from "@/components/StatusBadge";
import { EmptyState } from "@/components/EmptyState";
import { formatDate } from "@/lib/format";
import { balanceLabel, canCancelLeave, dayPartLabel, sortBalances } from "@/lib/leave";
import { LeaveApplyForm } from "./LeaveApplyForm";
import { CancelLeaveButton } from "./CancelLeaveButton";
import { LeaveBalanceForm } from "./LeaveBalanceForm";
import { AdjustBalanceForm } from "./AdjustBalanceForm";
import { getCurrentSession } from "@/lib/auth/session";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try {
    return await promise;
  } catch {
    return null;
  }
}

export default async function LeavePage({ searchParams }: { searchParams: Promise<{ employeeId?: string }> }) {
  const employeeId = (await searchParams).employeeId?.trim() ?? "";
  let balances: LeaveBalance[];
  try {
    balances = await apiClient.get<LeaveBalance[]>("/api/v1/leave/balances/me");
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section aria-labelledby="leave-heading">
          <PageHeader title="Leave" />
          <AuthRequiredNotice />
        </section>
      );
    }
    throw error;
  }

  const [leaveTypes, requests] = await Promise.all([
    safe(apiClient.get<LeaveType[]>("/api/v1/leave/types")),
    safe(apiClient.get<PageResponse<LeaveRequest>>("/api/v1/leave/requests?size=15")),
  ]);

  const leaveTypeById = new Map((leaveTypes ?? []).map((type) => [type.id, type.name]));

  const session = await safe(getCurrentSession());
  const canAllocate = session?.permissions?.includes("leave.approve.all") ?? false;
  const employeeBalances =
    canAllocate && employeeId
      ? await safe(apiClient.get<LeaveBalance[]>(`/api/v1/leave/balances?employeeId=${encodeURIComponent(employeeId)}`))
      : null;

  const employees = canAllocate ? await loadEmployeeOptions() : null;

  return (
    <EmployeeOptionsProvider options={employees}>
    <section aria-labelledby="leave-heading">
      <PageHeader title="Leave" description="View your balances and manage leave requests." />

      <div className="card-grid grid-3">
        {balances.length === 0 ? (
          <div className="card">
            <EmptyState message="No leave balances have been allocated yet." icon="leave" />
          </div>
        ) : (
          sortBalances(balances, leaveTypeById).map((balance) => (
            <StatCard
              key={balance.id}
              label={balanceLabel(leaveTypeById.get(balance.leaveTypeId), balance.periodYear)}
              value={`${balance.available} days`}
              hint={`${balance.used} used of ${balance.allocated} allocated`}
              icon="leave"
            />
          ))
        )}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Your requests</h2>
        </div>
        {!requests || requests.items.length === 0 ? (
          <EmptyState message="No leave requests yet." icon="leave" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Type</th>
                <th>Dates</th>
                <th>Units</th>
                <th>Status</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {requests.items.map((request) => (
                <tr key={request.id}>
                  <td>{leaveTypeById.get(request.leaveTypeId) ?? "Leave"}</td>
                  <td>
                    {formatDate(request.startDate)} &ndash; {formatDate(request.endDate)}
                    {dayPartLabel(request.dayPart) && <span className="muted"> ({dayPartLabel(request.dayPart)})</span>}
                  </td>
                  <td>{request.units}</td>
                  <td>
                    <StatusBadge status={request.status} />
                  </td>
                  <td>{canCancelLeave(request.status) && <CancelLeaveButton id={request.id} />}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Apply for leave</h2>
        </div>
        {!leaveTypes || leaveTypes.length === 0 ? (
          <EmptyState message="No leave types are configured yet." icon="leave" />
        ) : (
          <LeaveApplyForm leaveTypes={leaveTypes} />
        )}
      </div>

      {canAllocate && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Allocate leave balance</h2>
          </div>
          <LeaveBalanceForm leaveTypes={leaveTypes ?? []} />

          <h3>Adjust an existing balance</h3>
          <form className="form-grid">
            <label>
              Employee
              <EmployeeSelect name="employeeId" required defaultValue={employeeId} />
            </label>
            <div>
              <button type="submit" className="btn btn-ghost">Load balances</button>
            </div>
          </form>
          {employeeId && employeeBalances === null && (
            <p role="alert" className="field-error">Balances could not be loaded for that employee.</p>
          )}
          {employeeBalances?.length === 0 && <p>No balances are allocated to this employee.</p>}
          {employeeBalances && employeeBalances.length > 0 && (
            <table className="data-table">
              <thead>
                <tr>
                  <th>Balance</th>
                  <th>Used</th>
                  <th>Allocated</th>
                </tr>
              </thead>
              <tbody>
                {sortBalances(employeeBalances, leaveTypeById).map((balance) => (
                  <tr key={balance.id}>
                    <td>{balanceLabel(leaveTypeById.get(balance.leaveTypeId), balance.periodYear)}</td>
                    <td>{balance.used}</td>
                    <td>
                      <AdjustBalanceForm id={balance.id} allocated={balance.allocated} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}
    </section>
    </EmployeeOptionsProvider>
  );
}
