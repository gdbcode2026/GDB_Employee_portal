import { apiClient, ApiError } from "@/lib/api/client";
import { EmployeeOptionsProvider, EmployeeSelect } from "@/components/EmployeePicker";
import { employeeName, loadEmployeeOptions } from "@/lib/employees";
import type { OrganizationChartResponse, PageResponse } from "@/lib/api/types";
import { formatDate } from "@/lib/format";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PermissionDeniedNotice } from "@/components/PermissionDeniedNotice";
import { EmptyState } from "@/components/EmptyState";
import { PageHeader } from "@/components/PageHeader";
import { Icon } from "@/components/icons";
import { getCurrentSession } from "@/lib/auth/session";
import { CreateDepartmentForm, CreateTeamForm, CreateReportingRelationForm } from "./AdminForms";
import { EditOrgUnitForm, EndReportingRelationForm } from "./EditForms";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try {
    return await promise;
  } catch {
    return null;
  }
}

export default async function OrganizationPage({ searchParams }: { searchParams: Promise<{ employeeRef?: string }> }) {
  const employeeRef = (await searchParams).employeeRef?.trim() ?? "";
  try {
    const chart = await apiClient.get<OrganizationChartResponse>("/api/v1/organization/chart");
    const session = await safe(getCurrentSession());
    const canManage = session?.permissions.includes("organization.manage") ?? false;

    const relations =
      canManage && employeeRef
        ? await safe(
            apiClient.get<PageResponse<{ id: string; managerEmployeeRef: string; effectiveStartDate: string }>>(
              `/api/v1/organization/reporting-relations?employeeRef=${encodeURIComponent(employeeRef)}&status=ACTIVE`,
            ),
          )
        : null;
    const employees = canManage ? await loadEmployeeOptions() : null;

    return (
      <EmployeeOptionsProvider options={employees}>
      <section aria-labelledby="organization-heading">
        <PageHeader
          title="Organization"
          description="Departments and teams across Grow Digital Bridge."
        />
        {chart.departments.length === 0 ? (
          <div className="card">
            <EmptyState message="No departments have been set up yet." icon="organization" />
          </div>
        ) : (
          <ul className="org-chart">
            {chart.departments.map((department) => (
              <li key={department.id} className="org-dept-card">
                <div style={{ display: "flex", alignItems: "center", gap: "0.6rem" }}>
                  <span className="stat-icon">
                    <Icon name="building" size={17} />
                  </span>
                  <h3 style={{ margin: 0 }}>{department.name}</h3>
                  <span className="code-badge">{department.code}</span>
                </div>
                {canManage && (
                  <details>
                    <summary>Edit department</summary>
                    <EditOrgUnitForm kind="department" unit={department} />
                  </details>
                )}
                {department.teams.length === 0 ? (
                  <p className="muted" style={{ marginTop: "0.75rem" }}>
                    No teams in this department.
                  </p>
                ) : (
                  <ul className="team-list">
                    {department.teams.map((team) => (
                      <li key={team.id}>
                        <span>{team.name}</span>
                        <span className="code-badge">{team.code}</span>
                        {canManage && (
                          <details>
                            <summary>Edit</summary>
                            <EditOrgUnitForm kind="team" unit={team} />
                          </details>
                        )}
                      </li>
                    ))}
                  </ul>
                )}
              </li>
            ))}
          </ul>
        )}

        {canManage && (
          <>
            <div className="card" style={{ marginTop: "1.25rem" }}>
              <div className="card-header">
                <h2>Create department</h2>
              </div>
              <CreateDepartmentForm />
            </div>

            <div className="card" style={{ marginTop: "1.25rem" }}>
              <div className="card-header">
                <h2>Create team</h2>
              </div>
              <CreateTeamForm
                departments={chart.departments.map((d) => ({ id: d.id, name: d.name }))}
              />
            </div>

            <div className="card" style={{ marginTop: "1.25rem" }}>
              <div className="card-header">
                <h2>Create reporting relation</h2>
              </div>
              <p className="muted">Assign an employee to report to a manager. Pick the employee and their manager.</p>
              <CreateReportingRelationForm />
            </div>

            <div className="card" style={{ marginTop: "1.25rem" }}>
              <div className="card-header">
                <h2>End a reporting line</h2>
              </div>
              <form className="form-grid">
                <label>
                  Employee
                  <EmployeeSelect name="employeeRef" required defaultValue={employeeRef} />
                </label>
                <div>
                  <button type="submit" className="btn btn-ghost">Find reporting line</button>
                </div>
              </form>
              {employeeRef && relations === null && (
                <p role="alert" className="field-error">Reporting lines could not be loaded for that employee.</p>
              )}
              {relations?.items.length === 0 && <p>This employee has no active reporting line.</p>}
              {relations?.items.map((relation) => (
                <div key={relation.id}>
                  <p>
                    Reports to {employeeName(employees, relation.managerEmployeeRef)} since {formatDate(relation.effectiveStartDate)}
                  </p>
                  <EndReportingRelationForm id={relation.id} />
                </div>
              ))}
            </div>
          </>
        )}
      </section>
      </EmployeeOptionsProvider>
    );
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section aria-labelledby="organization-heading">
          <PageHeader title="Organization" />
          <AuthRequiredNotice />
        </section>
      );
    }
    if (error instanceof ApiError && error.status === 403) {
      return (
        <section aria-labelledby="organization-heading">
          <PageHeader title="Organization" />
          <PermissionDeniedNotice />
        </section>
      );
    }
    throw error;
  }
}
