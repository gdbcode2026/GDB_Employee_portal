"use client";

import { EmployeeSelect } from "@/components/EmployeePicker";
import { useActionState } from "react";
import { decideTask, delegateTask, cancelWorkflowInstance, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function TaskDecisionButtons({ instanceId, taskId }: { instanceId: string; taskId: string }) {
  const [state, action, pending] = useActionState(decideTask, initialState);

  return (
    <div style={{ display: "flex", gap: "0.4rem", flexWrap: "wrap" }}>
      <form action={action}>
        <input type="hidden" name="instanceId" value={instanceId} />
        <input type="hidden" name="taskId" value={taskId} />
        <input type="hidden" name="decision" value="APPROVED" />
        <button type="submit" className="btn btn-primary btn-sm" disabled={pending}>
          {pending ? "…" : "Approve"}
        </button>
      </form>
      <form action={action}>
        <input type="hidden" name="instanceId" value={instanceId} />
        <input type="hidden" name="taskId" value={taskId} />
        <input type="hidden" name="decision" value="REJECTED" />
        <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
          {pending ? "…" : "Reject"}
        </button>
      </form>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
    </div>
  );
}

export function DelegateTaskForm({ instanceId, taskId }: { instanceId: string; taskId: string }) {
  const [state, action, pending] = useActionState(delegateTask, initialState);

  return (
    <form action={action} style={{ display: "flex", gap: "0.4rem", alignItems: "flex-end", flexWrap: "wrap" }}>
      <input type="hidden" name="instanceId" value={instanceId} />
      <input type="hidden" name="taskId" value={taskId} />
      <label className="field" style={{ flex: 1, minWidth: "10rem" }}>
        <span className="field-label">Delegate to</span>
        <EmployeeSelect name="delegateRef" required />
      </label>
      <label className="field" style={{ flex: 1, minWidth: "10rem" }}>
        <span className="field-label">Ends at</span>
        <input name="endsAt" type="datetime-local" required className="field-input" />
      </label>
      <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
        {pending ? "Delegating…" : "Delegate"}
      </button>
      {state.status !== "idle" && (
        <p role="alert" className={state.status === "error" ? "field-error" : "field-success"}>
          {state.message}
        </p>
      )}
    </form>
  );
}

export function CancelInstanceButton({ id }: { id: string }) {
  const [state, action, pending] = useActionState(cancelWorkflowInstance, initialState);

  return (
    <form action={action} style={{ display: "inline" }}>
      <input type="hidden" name="id" value={id} />
      <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
        {pending ? "Cancelling…" : "Cancel"}
      </button>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
    </form>
  );
}
