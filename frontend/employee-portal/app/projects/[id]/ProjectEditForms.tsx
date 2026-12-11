"use client";

import { EmployeeSelect } from "@/components/EmployeePicker";
import { useActionState } from "react";
import type { Project } from "@/lib/api/types";
import type { EmployeeOption } from "@/lib/employees";
import { updateProject, assignTask, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function EditProjectForm({ project }: { project: Project }) {
  const [state, formAction, pending] = useActionState(updateProject, initialState);

  return (
    <form action={formAction} className="form-grid">
      <input type="hidden" name="projectId" value={project.id} />
      <label>
        Name
        <input name="name" required defaultValue={project.name} />
      </label>
      <label>
        Status
        <select name="status" key={project.status} defaultValue={project.status}>
          <option value="ACTIVE">Active</option>
          <option value="INACTIVE">Inactive</option>
        </select>
      </label>
      <div>
        <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
          {pending ? "Saving…" : "Save project"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}

export function AssignTaskForm({ projectId, taskId, assigneeRef, memberOptions }: { projectId: string; taskId: string; assigneeRef: string | null; memberOptions: EmployeeOption[] }) {
  const [state, formAction, pending] = useActionState(assignTask, initialState);

  return (
    <form action={formAction} className="form-grid">
      <input type="hidden" name="projectId" value={projectId} />
      <input type="hidden" name="taskId" value={taskId} />
      <EmployeeSelect name="assigneeRef" aria-label="Assignee" required defaultValue={assigneeRef ?? ""} options={memberOptions} placeholder="Select a member" />
      <div>
        <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
          {pending ? "Saving…" : "Assign"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}
