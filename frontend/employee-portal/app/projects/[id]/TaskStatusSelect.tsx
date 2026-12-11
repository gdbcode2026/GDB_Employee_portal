"use client";

import { useActionState, useRef } from "react";
import { updateTaskStatus, type ActionState } from "./actions";
import type { ProjectTaskStatus } from "@/lib/api/types";

const initialState: ActionState = { status: "idle" };

const STATUS_OPTIONS: { value: ProjectTaskStatus; label: string }[] = [
  { value: "TODO", label: "To Do" },
  { value: "IN_PROGRESS", label: "In Progress" },
  { value: "DONE", label: "Done" },
  { value: "CANCELLED", label: "Cancelled" },
];

export function TaskStatusSelect({
  taskId,
  projectId,
  currentStatus,
}: {
  taskId: string;
  projectId: string;
  currentStatus: ProjectTaskStatus;
}) {
  const [state, formAction, isPending] = useActionState(updateTaskStatus, initialState);
  const formRef = useRef<HTMLFormElement>(null);

  return (
    <form action={formAction} ref={formRef} style={{ display: "inline" }}>
      <input type="hidden" name="taskId" value={taskId} />
      <input type="hidden" name="projectId" value={projectId} />
      <select
        name="status"
        key={currentStatus}
        defaultValue={currentStatus}
        disabled={isPending}
        onChange={() => formRef.current?.requestSubmit()}
        style={{ fontSize: "0.82rem", padding: "0.2rem 0.4rem" }}
      >
        {STATUS_OPTIONS.map((opt) => (
          <option key={opt.value} value={opt.value}>{opt.label}</option>
        ))}
      </select>
      {state.status === "error" && (
        <span className="field-error" style={{ marginLeft: "0.5rem", fontSize: "0.8rem" }}>{state.message}</span>
      )}
    </form>
  );
}
