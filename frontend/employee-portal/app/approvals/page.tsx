import { apiClient, ApiError } from "@/lib/api/client";
import type {
  AttendanceCorrection,
  EmployeeResponse,
  EmployeeSummary,
  LeaveRequest,
  LeaveType,
  PageResponse,
  RegularizationRequest,
  WfhRequest,
} from "@/lib/api/types";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { EmptyState } from "@/components/EmptyState";
import { StatusBadge } from "@/components/StatusBadge";
import { describeTimeChange, escalationLabel, excludeOwn } from "@/lib/approvals";
import { dayPartLabel } from "@/lib/leave";
import { formatDate, formatTime } from "@/lib/format";
import { DecisionButtons } from "./DecisionButtons";

type Result<T> = { ok: true; value: T } | { ok: false; status: number };

async function attempt<T>(promise: Promise<T>): Promise<Result<T>> {
  try {
    return { ok: true, value: await promise };
  } catch (error) {
    return { ok: false, status: error instanceof ApiError ? error.status : 0 };
  }
}

const items = <T,>(result: Result<PageResponse<T>>): T[] => (result.ok ? result.value.items : []);

export default async function ApprovalsPage() {
  const me = await attempt(apiClient.get<EmployeeResponse>("/api/v1/employees/me"));
  if (!me.ok && me.status === 401) {
    return (
      <section aria-labelledby="approvals-heading">
        <PageHeader title="Approvals" />
        <AuthRequiredNotice />
      </section>
    );
  }
  const ownId = me.ok ? me.value.id : null;

  const [awaiting, escalated, regularizations, wfh, leaveTypes, roster, corrections] = await Promise.all([
    attempt(apiClient.get<PageResponse<LeaveRequest>>("/api/v1/leave/requests/awaiting-my-decision")),
    attempt(apiClient.get<PageResponse<LeaveRequest>>("/api/v1/leave/requests/needs-escalation")),
    attempt(apiClient.get<PageResponse<RegularizationRequest>>("/api/v1/attendance/regularizations?status=SUBMITTED&size=50")),
    attempt(apiClient.get<PageResponse<WfhRequest>>("/api/v1/attendance/wfh-requests?status=SUBMITTED&size=50")),
    attempt(apiClient.get<LeaveType[]>("/api/v1/leave/types")),
    attempt(apiClient.get<PageResponse<EmployeeSummary>>("/api/v1/employees?size=200")),
    attempt(apiClient.get<PageResponse<AttendanceCorrection>>("/api/v1/attendance/corrections?status=SUBMITTED&size=50")),
  ]);

  const typeName = new Map((leaveTypes.ok ? leaveTypes.value : []).map((type) => [type.id, type.name]));
  const personName = new Map(
    items(roster).map((employee) => [employee.id, `${employee.firstName} ${employee.lastName}`] as const),
  );
  const who = (employeeRef: string) => personName.get(employeeRef) ?? `Employee ${employeeRef.slice(0, 8)}`;

  const leaveRows = items(awaiting);
  const escalationRows = items(escalated);
  // The attendance lists also contain the caller's own requests; nobody may decide their own.
  const regularizationRows = excludeOwn(items(regularizations), ownId);
  const wfhRows = excludeOwn(items(wfh), ownId);
  const correctionRows = excludeOwn(items(corrections), ownId);
  const noLeaveApproval = !awaiting.ok && awaiting.status === 403;

  return (
    <section aria-labelledby="approvals-heading">
      <PageHeader
        title="Approvals"
        description="Requests waiting for your decision. You can never decide your own request."
      />

      <div className="card">
        <div className="card-header">
          <h2>Leave</h2>
        </div>
        {noLeaveApproval ? (
          <EmptyState message="Your account cannot approve leave requests." icon="leave" />
        ) : leaveRows.length === 0 ? (
          <EmptyState message="No leave requests are waiting for you." icon="leave" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Employee</th>
                <th>Type</th>
                <th>Dates</th>
                <th>Days</th>
                <th>Reason</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {leaveRows.map((request) => (
                <tr key={request.id}>
                  <td>{who(request.employeeRef)}</td>
                  <td>{typeName.get(request.leaveTypeId) ?? "Leave"}</td>
                  <td>
                    {formatDate(request.startDate)} &ndash; {formatDate(request.endDate)}
                    {dayPartLabel(request.dayPart) && <span className="muted"> ({dayPartLabel(request.dayPart)})</span>}
                  </td>
                  <td>{request.units}</td>
                  <td>{request.reason ?? ""}</td>
                  <td>
                    <DecisionButtons kind="leave" id={request.id} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {escalated.ok && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Needs escalation</h2>
          </div>
          <p className="muted">
            Pending leave that cannot follow the normal manager route. Nothing here moves on its own: HR or a Super
            Admin works this list by hand.
          </p>
          {escalationRows.length === 0 ? (
            <EmptyState message="Nothing needs escalation that you can decide." icon="leave" />
          ) : (
            <table className="data-table">
              <thead>
                <tr>
                  <th>Employee</th>
                  <th>Dates</th>
                  <th>Why</th>
                  <th>Status</th>
                  <th />
                </tr>
              </thead>
              <tbody>
                {escalationRows.map((request) => (
                  <tr key={request.id}>
                    <td>{who(request.employeeRef)}</td>
                    <td>
                      {formatDate(request.startDate)} &ndash; {formatDate(request.endDate)}
                      {dayPartLabel(request.dayPart) && <span className="muted"> ({dayPartLabel(request.dayPart)})</span>}
                    </td>
                    <td>{escalationLabel(request.escalationStatus)}</td>
                    <td>
                      <StatusBadge status={request.status} />
                    </td>
                    <td>
                      <DecisionButtons kind="leave" id={request.id} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Attendance regularization</h2>
        </div>
        {regularizationRows.length === 0 ? (
          <EmptyState message="No regularization requests are waiting for you." icon="attendance" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Employee</th>
                <th>Date</th>
                <th>Check in</th>
                <th>Check out</th>
                <th>Reason</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {regularizationRows.map((request) => (
                <tr key={request.id}>
                  <td>{who(request.employeeRef)}</td>
                  <td>{formatDate(request.workDate)}</td>
                  <td>{request.requestedCheckInAt ? formatTime(request.requestedCheckInAt) : "—"}</td>
                  <td>{request.requestedCheckOutAt ? formatTime(request.requestedCheckOutAt) : "—"}</td>
                  <td>{request.reason}</td>
                  <td>
                    <DecisionButtons kind="regularization" id={request.id} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Corrections to finalized attendance</h2>
        </div>
        {correctionRows.length === 0 ? (
          <EmptyState message="No attendance corrections are waiting for you." icon="attendance" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Employee</th>
                <th>Date</th>
                <th>Check in</th>
                <th>Check out</th>
                <th>Reason</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {correctionRows.map((correction) => (
                <tr key={correction.id}>
                  <td>{who(correction.employeeRef)}</td>
                  <td>{formatDate(correction.workDate)}</td>
                  <td>{describeTimeChange(correction.originalCheckInAt, correction.proposedCheckInAt, formatTime)}</td>
                  <td>{describeTimeChange(correction.originalCheckOutAt, correction.proposedCheckOutAt, formatTime)}</td>
                  <td>{correction.reason}</td>
                  <td>
                    <DecisionButtons kind="correction" id={correction.id} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Work from home</h2>
        </div>
        {wfhRows.length === 0 ? (
          <EmptyState message="No work-from-home requests are waiting for you." icon="attendance" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Employee</th>
                <th>Dates</th>
                <th>Reason</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {wfhRows.map((request) => (
                <tr key={request.id}>
                  <td>{who(request.employeeRef)}</td>
                  <td>
                    {formatDate(request.startDate)} &ndash; {formatDate(request.endDate)}
                  </td>
                  <td>{request.reason}</td>
                  <td>
                    <DecisionButtons kind="wfh" id={request.id} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </section>
  );
}
