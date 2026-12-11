"use client";

import { useActionState } from "react";
import {
  processRun,
  submitRun,
  approveRun,
  rejectRun,
  finalizeRun,
  createAdjustment,
  type ActionState,
} from "./actions";

const init: ActionState = { status: "idle" };

function ActionBtn({
  action,
  id,
  label,
  pending,
  className,
  confirmText,
}: {
  action: (prev: ActionState, formData: FormData) => Promise<ActionState>;
  id: string;
  label: string;
  pending: string;
  className: string;
  confirmText?: string;
}) {
  const [state, formAction, isPending] = useActionState(action, init);
  return (
    <form action={formAction} style={{ display: "inline" }}>
      <input type="hidden" name="id" value={id} />
      <button
        type="submit"
        className={`btn btn-sm ${className}`}
        disabled={isPending}
        onClick={(event) => {
          if (confirmText && !window.confirm(confirmText)) event.preventDefault();
        }}
      >
        {isPending ? pending : label}
      </button>
      {state.status === "error" && <span className="field-error">{state.message}</span>}
    </form>
  );
}

const statusActions: Record<string, { action: (p: ActionState, f: FormData) => Promise<ActionState>; label: string; pending: string; cls: string }[]> = {
  DRAFT: [{ action: processRun, label: "Process", pending: "Processing…", cls: "btn-primary" }],
  CALCULATION_FAILED: [{ action: processRun, label: "Retry", pending: "Processing…", cls: "btn-primary" }],
  CALCULATED: [{ action: submitRun, label: "Submit", pending: "Submitting…", cls: "btn-primary" }],
  PENDING_APPROVAL: [
    { action: approveRun, label: "Approve", pending: "Approving…", cls: "btn-primary" },
    { action: rejectRun, label: "Reject", pending: "Rejecting…", cls: "btn-ghost" },
  ],
  APPROVED: [{ action: finalizeRun, label: "Finalize", pending: "Finalizing…", cls: "btn-primary" }],
  REJECTED: [{ action: processRun, label: "Reprocess", pending: "Processing…", cls: "btn-primary" }],
  FINALIZED: [{ action: createAdjustment, label: "Adjustment", pending: "Creating…", cls: "btn-ghost" }],
};

const approvalActions = new Set([approveRun, rejectRun, finalizeRun]);

export function PayrollRunActions({ id, status, canProcess, canApprove }: { id: string; status: string; canProcess: boolean; canApprove: boolean }) {
  const actions = (statusActions[status] ?? []).filter((a) => (approvalActions.has(a.action) ? canApprove : canProcess));
  if (actions.length === 0) return null;
  return (
    <div style={{ display: "flex", gap: "0.3rem", flexWrap: "wrap" }}>
      {actions.map((a) => (
        <ActionBtn key={a.label} action={a.action} id={id} label={a.label} pending={a.pending} className={a.cls} confirmText={a.action === finalizeRun ? "Finalize this run? This cannot be undone." : undefined} />
      ))}
    </div>
  );
}
