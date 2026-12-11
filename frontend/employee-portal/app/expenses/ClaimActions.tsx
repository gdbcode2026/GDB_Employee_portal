"use client";

import { useActionState } from "react";
import { submitExpenseClaim, cancelExpenseClaim, approveExpenseClaim, rejectExpenseClaim, reimburseExpenseClaim, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function ClaimActions({
  id,
  status,
  canDecide,
  canReimburse,
}: {
  id: string;
  status: string;
  canDecide: boolean;
  canReimburse: boolean;
}) {
  const [submitState, submitAction, submitPending] = useActionState(submitExpenseClaim, initialState);
  const [cancelState, cancelAction, cancelPending] = useActionState(cancelExpenseClaim, initialState);
  const [approveState, approveAction, approvePending] = useActionState(approveExpenseClaim, initialState);
  const [rejectState, rejectAction, rejectPending] = useActionState(rejectExpenseClaim, initialState);
  const [reimburseState, reimburseAction, reimbursePending] = useActionState(reimburseExpenseClaim, initialState);

  const errorMsg = [submitState, cancelState, approveState, rejectState, reimburseState]
    .find((s) => s.status === "error")?.message;

  const buttons: React.ReactNode[] = [];

  if (status === "DRAFT") {
    buttons.push(
      <form key="submit" action={submitAction}>
        <input type="hidden" name="id" value={id} />
        <button type="submit" className="btn btn-primary btn-sm" disabled={submitPending}>
          {submitPending ? "Submitting…" : "Submit"}
        </button>
      </form>,
      <form key="cancel" action={cancelAction}>
        <input type="hidden" name="id" value={id} />
        <button type="submit" className="btn btn-ghost btn-sm" disabled={cancelPending}>
          {cancelPending ? "Cancelling…" : "Cancel"}
        </button>
      </form>,
    );
  }

  if (status === "SUBMITTED" && canDecide) {
    buttons.push(
      <form key="approve" action={approveAction}>
        <input type="hidden" name="id" value={id} />
        <button type="submit" className="btn btn-primary btn-sm" disabled={approvePending}>
          {approvePending ? "Approving…" : "Approve"}
        </button>
      </form>,
      <form key="reject" action={rejectAction}>
        <input type="hidden" name="id" value={id} />
        <button type="submit" className="btn btn-ghost btn-sm" disabled={rejectPending}>
          {rejectPending ? "Rejecting…" : "Reject"}
        </button>
      </form>,
    );
  }

  if (status === "APPROVED" && canReimburse) {
    buttons.push(
      <form key="reimburse" action={reimburseAction}>
        <input type="hidden" name="id" value={id} />
        <button type="submit" className="btn btn-primary btn-sm" disabled={reimbursePending}>
          {reimbursePending ? "Processing…" : "Reimburse"}
        </button>
      </form>,
    );
  }

  if (buttons.length === 0) return null;

  return (
    <div style={{ display: "flex", gap: "0.4rem", flexWrap: "wrap" }}>
      {buttons}
      {errorMsg && <p role="alert" className="field-error">{errorMsg}</p>}
    </div>
  );
}
