import { apiClient, ApiError } from "@/lib/api/client";
import { EmployeeOptionsProvider } from "@/components/EmployeePicker";
import { employeeName, loadEmployeeOptions } from "@/lib/employees";
import type { PageResponse, Project, ProjectTask, ProjectMember } from "@/lib/api/types";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { StatusBadge } from "@/components/StatusBadge";
import { EmptyState } from "@/components/EmptyState";
import { formatDate } from "@/lib/format";
import { getCurrentSession } from "@/lib/auth/session";
import { CreateTaskForm } from "./CreateTaskForm";
import { TaskStatusSelect } from "./TaskStatusSelect";
import { AddMemberForm } from "./AddMemberForm";
import { MemberEditForm } from "./MemberEditForm";
import { EditProjectForm, AssignTaskForm } from "./ProjectEditForms";
import Link from "next/link";
import { notFound } from "next/navigation";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try {
    return await promise;
  } catch {
    return null;
  }
}

export default async function ProjectDetailPage({
  params,
  searchParams,
}: {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ page?: string }>;
}) {
  const { id } = await params;
  const { page: pageParam } = await searchParams;
  const page = Number.parseInt(pageParam ?? "0", 10) || 0;

  let project: Project;
  try {
    project = await apiClient.get<Project>(`/api/v1/projects/${id}`);
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section>
          <PageHeader title="Project" />
          <AuthRequiredNotice />
        </section>
      );
    }
    if (error instanceof ApiError && error.status === 404) {
      notFound();
    }
    throw error;
  }

  const tasks = await safe(
    apiClient.get<PageResponse<ProjectTask>>(`/api/v1/projects/${id}/tasks?page=${page}&size=25&sort=createdAt,desc`),
  );

  const members = await safe(apiClient.get<ProjectMember[]>(`/api/v1/projects/${id}/members`));

  const session = await safe(getCurrentSession());
  const permissions = session?.permissions ?? [];
  const canCreateTasks = permissions.includes("project.manage") || permissions.includes("task.manage.team");
  const canManageTasks =
    permissions.includes("project.manage") ||
    permissions.includes("task.manage.team") ||
    permissions.includes("task.manage.self");

  const employees = true ? await loadEmployeeOptions() : null;

  const memberOptions = (members ?? [])
    .filter((member) => member.status === "ACTIVE")
    .map((member) => ({ id: member.employeeRef, label: employeeName(employees, member.employeeRef) }));

  return (
    <EmployeeOptionsProvider options={employees}>
    <section>
      <PageHeader title={project.name} description={`${project.code} — ${project.status}`} />

      <p>
        <Link href="/projects">&larr; Back to Projects</Link>
      </p>

      {permissions.includes("project.manage") && (
        <details>
          <summary>Edit project</summary>
          <EditProjectForm key={`${project.name}-${project.status}`} project={project} />
        </details>
      )}

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Tasks</h2>
        </div>
        {!tasks || tasks.items.length === 0 ? (
          <EmptyState message="No tasks in this project yet." icon="projects" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Title</th>
                <th>Priority</th>
                <th>Due</th>
                <th>Status</th>
                {canCreateTasks && <th>Assignee</th>}
              </tr>
            </thead>
            <tbody>
              {tasks.items.map((task) => (
                <tr key={task.id}>
                  <td>
                    <div>{task.title}</div>
                    {task.description && (
                      <div className="muted" style={{ fontSize: "0.82rem" }}>{task.description}</div>
                    )}
                  </td>
                  <td>{task.priority}</td>
                  <td>{formatDate(task.dueDate)}</td>
                  <td>
                    {canManageTasks ? (
                      <TaskStatusSelect taskId={task.id} projectId={id} currentStatus={task.status} />
                    ) : (
                      <StatusBadge status={task.status} />
                    )}
                  </td>
                  {canCreateTasks && (
                    <td>
                      <AssignTaskForm key={task.assigneeRef ?? ""} projectId={id} taskId={task.id} assigneeRef={task.assigneeRef} memberOptions={memberOptions} />
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {canCreateTasks && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Create a task</h2>
          </div>
          <CreateTaskForm projectId={id} memberOptions={memberOptions} />
        </div>
      )}

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Members</h2>
        </div>
        {!members || members.length === 0 ? (
          <EmptyState message="No members have been added to this project." icon="directory" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Employee</th>
                <th>Role</th>
                <th>Status</th>
                {permissions.includes("project.manage") && <th>Edit</th>}
              </tr>
            </thead>
            <tbody>
              {members.map((member) => (
                <tr key={member.id}>
                  <td>{employeeName(employees, member.employeeRef)}</td>
                  <td>{member.role}</td>
                  <td>
                    <StatusBadge status={member.status} />
                  </td>
                  {permissions.includes("project.manage") && (
                    <td>
                      <MemberEditForm projectId={id} member={member} />
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {permissions.includes("project.manage") && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Add a member</h2>
          </div>
          <AddMemberForm projectId={id} />
        </div>
      )}
    </section>
    </EmployeeOptionsProvider>
  );
}
