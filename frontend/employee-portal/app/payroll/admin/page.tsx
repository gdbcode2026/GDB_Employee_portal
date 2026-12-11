import { apiClient, ApiError } from "@/lib/api/client";
import { EmployeeOptionsProvider, EmployeeSelect } from "@/components/EmployeePicker";
import { employeeName, loadEmployeeOptions } from "@/lib/employees";
import type {
  PayrollPeriod,
  PayrollRun,
  PayComponent,
  EmployeeCompensation,
  StatutoryProfile,
  StatutoryRule,
  PayrollException,
  PageResponse,
} from "@/lib/api/types";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PermissionDeniedNotice } from "@/components/PermissionDeniedNotice";
import { PageHeader } from "@/components/PageHeader";
import { EmptyState } from "@/components/EmptyState";
import { StatusBadge } from "@/components/StatusBadge";
import { formatDate } from "@/lib/format";
import { getCurrentSession } from "@/lib/auth/session";
import { PayrollRunActions } from "../PayrollRunActions";
import {
  CreatePeriodForm,
  CreateRunForm,
  CreatePayComponentForm,
  CompensationForm,
  PayComponentEditForm,
  StatutoryRuleForm,
  StatutoryRuleActions,
  UpsertStatutoryProfileForm,
  ResolveExceptionButton,
} from "../PayrollAdminForms";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try {
    return await promise;
  } catch {
    return null;
  }
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export default async function PayrollAdminPage({ searchParams }: { searchParams: Promise<{ employeeRef?: string }> }) {
  const employeeRef = (await searchParams).employeeRef?.trim() ?? "";
  let session;
  try {
    session = await getCurrentSession();
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section>
          <PageHeader title="Payroll Administration" />
          <AuthRequiredNotice />
        </section>
      );
    }
    throw error;
  }

  const canProcess = session?.permissions?.includes("payroll.process") ?? false;
  const canApprove = session?.permissions?.includes("payroll.approve") ?? false;
  const hasAccess = canProcess || canApprove;

  if (!hasAccess) {
    return (
      <section>
        <PageHeader title="Payroll Administration" />
        <PermissionDeniedNotice message="You need payroll administration permissions to access this page." />
      </section>
    );
  }

  const [periods, runs, components, rules, exceptions] = await Promise.all([
    safe(apiClient.get<PayrollPeriod[]>("/api/v1/payroll/periods")),
    safe(apiClient.get<PageResponse<PayrollRun>>("/api/v1/payroll/runs?size=20&sort=createdAt,desc")),
    safe(apiClient.get<PageResponse<PayComponent>>("/api/v1/payroll/pay-components?size=50")),
    safe(apiClient.get<PageResponse<StatutoryRule>>("/api/v1/payroll/statutory-rules?size=50")),
    safe(apiClient.get<PageResponse<PayrollException>>("/api/v1/payroll/exceptions?size=50")),
  ]);

  const activeComponents = (components?.items ?? []).filter((c) => c.active);

  const lookup = canProcess && UUID.test(employeeRef);
  const compensations = lookup
    ? await safe(apiClient.get<PageResponse<EmployeeCompensation>>(`/api/v1/payroll/compensations?employeeRef=${employeeRef}&size=20`))
    : null;
  // A blank profile form must never replace a profile that merely failed to load.
  let profile: StatutoryProfile | null = null;
  let profileLoaded = false;
  if (lookup) {
    try {
      profile = await apiClient.get<StatutoryProfile>(`/api/v1/payroll/statutory-profiles/${employeeRef}`);
      profileLoaded = true;
    } catch (error) {
      profileLoaded = error instanceof ApiError && error.status === 404;
    }
  }

  const employees = hasAccess ? await loadEmployeeOptions() : null;

  return (
    <EmployeeOptionsProvider options={employees}>
    <section>
      <PageHeader title="Payroll Administration" description="Manage periods, runs, components, compensations, and statutory rules." />

      {/* Periods */}
      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Payroll periods</h2>
        </div>
        {!periods || periods.length === 0 ? (
          <EmptyState message="No payroll periods." icon="payroll" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Year</th>
                <th>Month</th>
                <th>Dates</th>
                <th>Cut-off</th>
                <th>Status</th>
              </tr>
            </thead>
            <tbody>
              {periods.map((p) => (
                <tr key={p.id}>
                  <td>{p.year}</td>
                  <td>{p.month}</td>
                  <td>{formatDate(p.startDate)} &ndash; {formatDate(p.endDate)}</td>
                  <td>{p.cutOffDate ? formatDate(p.cutOffDate) : "—"}</td>
                  <td><StatusBadge status={p.status} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {canProcess && (
          <div style={{ padding: "1rem" }}>
            <h3>Create a period</h3>
            <CreatePeriodForm />
          </div>
        )}
      </div>

      {/* Runs */}
      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Payroll runs</h2>
        </div>
        {!runs || runs.items.length === 0 ? (
          <EmptyState message="No payroll runs." icon="payroll" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Created</th>
                <th>Type</th>
                <th>Status</th>
                <th>Employees</th>
                <th>Exceptions</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {runs.items.map((r) => (
                <tr key={r.id}>
                  <td>{formatDate(r.createdAt)}</td>
                  <td>{r.runType}</td>
                  <td><StatusBadge status={r.status} /></td>
                  <td>{r.employeeCount}</td>
                  <td>{r.exceptionCount}</td>
                  <td><PayrollRunActions id={r.id} status={r.status} canProcess={canProcess} canApprove={canApprove} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {canProcess && periods && periods.length > 0 && (
          <div style={{ padding: "1rem" }}>
            <h3>Create a run</h3>
            <CreateRunForm periods={periods} />
          </div>
        )}
      </div>

      {/* Pay Components */}
      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Pay components</h2>
        </div>
        {!components || components.items.length === 0 ? (
          <EmptyState message="No pay components." icon="payroll" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Code</th>
                <th>Name</th>
                <th>Type</th>
                {canProcess && <th>Edit</th>}
                <th>Active</th>
              </tr>
            </thead>
            <tbody>
              {components.items.map((c) => (
                <tr key={c.id}>
                  <td>{c.code}</td>
                  <td>{c.name}</td>
                  <td>{c.type}</td>
                  {canProcess && <td><PayComponentEditForm component={c} /></td>}
                  <td>{c.active ? "Yes" : "No"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {canProcess && (
          <div style={{ padding: "1rem" }}>
            <h3>Create a pay component</h3>
            <CreatePayComponentForm />
          </div>
        )}
      </div>

      {/* Statutory Rules */}
      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Statutory rules</h2>
        </div>
        {!rules || rules.items.length === 0 ? (
          <EmptyState message="No statutory rules." icon="payroll" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Code</th>
                <th>Type</th>
                <th>Version</th>
                <th>Effective</th>
                <th>Calculation</th>
                <th>Status</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {rules.items.map((r) => (
                <tr key={r.id}>
                  <td>{r.code}</td>
                  <td>{r.ruleType}</td>
                  <td>v{r.ruleVersion}</td>
                  <td>{formatDate(r.effectiveFrom)}{r.effectiveTo ? ` – ${formatDate(r.effectiveTo)}` : ""}</td>
                  <td>{r.calculationType}</td>
                  <td><StatusBadge status={r.status} /></td>
                  <td>
                    {canApprove && <StatutoryRuleActions id={r.id} status={r.status} />}
                    {canProcess && r.status === "DRAFT" && (
                      <details>
                        <summary>Edit draft</summary>
                        <StatutoryRuleForm existing={r} />
                      </details>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {canProcess && (
          <div style={{ padding: "1rem" }}>
            <h3>Create a statutory rule</h3>
            <StatutoryRuleForm />
          </div>
        )}
      </div>

      {/* Employee compensation and statutory profile */}
      {canProcess && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Employee compensation and statutory profile</h2>
          </div>
          <div style={{ padding: "1rem" }}>
            <form className="form-grid">
              <label>
                Employee
                <EmployeeSelect name="employeeRef" required defaultValue={employeeRef} />
              </label>
              <div>
                <button type="submit" className="btn btn-primary">Load employee</button>
              </div>
            </form>
            {employeeRef && !lookup && <p role="alert" className="field-error">That is not a valid employee ID.</p>}
            {lookup && (
              <div key={employeeRef}>
                <h3>Compensation records</h3>
                {compensations === null ? (
                  <p role="alert" className="field-error">Compensation records could not be loaded.</p>
                ) : (
                  compensations.items.map((c) => (
                    <details key={`${c.id}-${c.updatedAt}`}>
                      <summary>
                        {formatDate(c.effectiveFrom)} – {c.effectiveTo ? formatDate(c.effectiveTo) : "open"} · {c.status}
                      </summary>
                      <CompensationForm components={activeComponents} employeeRef={employeeRef} existing={c} />
                    </details>
                  ))
                )}
                <h3>New compensation record</h3>
                <CompensationForm components={activeComponents} employeeRef={employeeRef} />
                <h3>Statutory profile</h3>
                {profileLoaded ? (
                  <UpsertStatutoryProfileForm key={profile?.updatedAt ?? "new"} employeeRef={employeeRef} profile={profile} />
                ) : (
                  <p role="alert" className="field-error">The profile could not be loaded, so editing is disabled.</p>
                )}
              </div>
            )}
          </div>
        </div>
      )}

      {/* Payroll Exceptions */}
      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Payroll exceptions</h2>
        </div>
        {!exceptions || exceptions.items.length === 0 ? (
          <EmptyState message="No payroll exceptions." icon="payroll" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Employee</th>
                <th>Reason</th>
                <th>Detected</th>
                <th>Status</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {exceptions.items.map((e) => (
                <tr key={e.id}>
                  <td>{employeeName(employees, e.employeeRef)}</td>
                  <td>{e.reason.replaceAll("_", " ")}</td>
                  <td>{formatDate(e.detectedAt)}</td>
                  <td><StatusBadge status={e.status} /></td>
                  <td>{canProcess && e.status === "OPEN" && <ResolveExceptionButton id={e.id} />}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </section>
    </EmployeeOptionsProvider>
  );
}
