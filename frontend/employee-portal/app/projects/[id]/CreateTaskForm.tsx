"use client";

import { EmployeeSelect } from "@/components/EmployeePicker";
import { useActionState } from "react";
import type { EmployeeOption } from "@/lib/employees";
import { createTask, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function CreateTaskForm({ projectId, memberOptions }: { projectId: string; memberOptions: EmployeeOption[] }) {
  const [state, formAction, isPending] = useActionState(createTask, initialState);

  return (
    <form action={formAction} className="inline-form">
      <input type="hidden" name="projectId" value={projectId} />
      <div className="form-row">
        <div>
          <label htmlFor="task-title">Title</label>
          <input id="task-title" name="title" type="text" required maxLength={200} placeholder="What needs to be done?" />
        </div>
        <div>
          <label htmlFor="task-priority">Priority</label>
          <select id="task-priority" name="priority" defaultValue="MEDIUM">
            <option value="LOW">Low</option>
            <option value="MEDIUM">Medium</option>
            <option value="HIGH">High</option>
          </select>
        </div>
        <div>
          <label htmlFor="task-dueDate">Due date</label>
          <input id="task-dueDate" name="dueDate" type="date" />
        </div>
        <div>
          <label htmlFor="task-assignee">Assign to</label>
          <EmployeeSelect id="task-assignee" name="assigneeRef" options={memberOptions} placeholder="Unassigned" />
        </div>
      </div>
      <div>
        <label htmlFor="task-description">Description</label>
        <textarea id="task-description" name="description" maxLength={2000} placeholder="Optional details" />
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create task"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
