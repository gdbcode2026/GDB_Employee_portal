import { apiClient, ApiError } from "@/lib/api/client";
import { EmployeeOptionsProvider } from "@/components/EmployeePicker";
import { loadEmployeeOptions } from "@/lib/employees";
import type { ApprovalTask, PageResponse, WorkflowDefinition, WorkflowInstance } from "@/lib/api/types";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { EmptyState } from "@/components/EmptyState";
import { StatusBadge } from "@/components/StatusBadge";
import { formatDate } from "@/lib/format";
import { getCurrentSession } from "@/lib/auth/session";
import { CreateDefinitionForm, StartInstanceForm } from "./WorkflowAdminForms";
import { TaskDecisionButtons, DelegateTaskForm, CancelInstanceButton } from "./TaskActions";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try { return await promise; } catch { return null; }
}

export default async function WorkflowsPage() {
  let myTasks: PageResponse<ApprovalTask>;
  try {
    myTasks = await apiClient.get<PageResponse<ApprovalTask>>("/api/v1/workflows/tasks/me?size=50");
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section aria-labelledby="workflows-heading">
          <PageHeader title="Workflows" />
          <AuthRequiredNotice />
        </section>
      );
    }
    throw error;
  }

  const session = await safe(getCurrentSession());
  const canManage = session?.permissions?.includes("workflow.manage") ?? false;

  const [instances, definitions] = await Promise.all([
    safe(apiClient.get<PageResponse<WorkflowInstance>>("/api/v1/workflows?size=20&sort=createdAt,desc")),
    canManage ? safe(apiClient.get<WorkflowDefinition[]>("/api/v1/workflows/definitions")) : null,
  ]);

  const pendingTasks = myTasks.items.filter((t) => t.status === "PENDING");

  const employees = canManage || pendingTasks.length > 0 ? await loadEmployeeOptions() : null;

  return (
    <EmployeeOptionsProvider options={employees}>
    <section aria-labelledby="workflows-heading">
      <PageHeader title="Workflows" description="Approval workflows and tasks assigned to you." />

      {/* My pending tasks */}
      <div className="card">
        <div className="card-header">
          <h2>My pending tasks</h2>
        </div>
        {pendingTasks.length === 0 ? (
          <EmptyState message="No tasks are waiting for your decision." icon="checkCircle" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Instance</th>
                <th>#</th>
                <th>Status</th>
                <th>Created</th>
                <th>Decide</th>
                <th>Delegate</th>
              </tr>
            </thead>
            <tbody>
              {pendingTasks.map((task) => (
                <tr key={task.id}>
                  <td className="muted" style={{ fontSize: "0.75rem" }}>{task.instanceId.slice(0, 8)}…</td>
                  <td>{task.sequenceNumber}</td>
                  <td><StatusBadge status={task.status} /></td>
                  <td>{formatDate(task.createdAt)}</td>
                  <td><TaskDecisionButtons instanceId={task.instanceId} taskId={task.id} /></td>
                  <td><DelegateTaskForm instanceId={task.instanceId} taskId={task.id} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {/* Workflow instances */}
      {instances && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Workflow instances</h2>
          </div>
          {instances.items.length === 0 ? (
            <EmptyState message="No workflow instances yet." icon="checkCircle" />
          ) : (
            <table className="data-table">
              <thead>
                <tr>
                  <th>ID</th>
                  <th>Subject type</th>
                  <th>Status</th>
                  <th>Tasks</th>
                  <th>Created</th>
                  {canManage && <th />}
                </tr>
              </thead>
              <tbody>
                {instances.items.map((instance) => (
                  <tr key={instance.id}>
                    <td className="muted" style={{ fontSize: "0.75rem" }}>{instance.id.slice(0, 8)}…</td>
                    <td>{instance.subjectType.replace(/_/g, " ")}</td>
                    <td><StatusBadge status={instance.status} /></td>
                    <td>{instance.tasks.length}</td>
                    <td>{formatDate(instance.createdAt)}</td>
                    {canManage && (
                      <td>
                        {instance.status === "RUNNING" && <CancelInstanceButton id={instance.id} />}
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      {/* Admin: create definition */}
      {canManage && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Create workflow definition</h2>
          </div>
          <CreateDefinitionForm />
        </div>
      )}

      {/* Admin: start instance */}
      {canManage && definitions && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Start workflow instance</h2>
          </div>
          <StartInstanceForm definitions={definitions} />
        </div>
      )}
    </section>
    </EmployeeOptionsProvider>
  );
}
