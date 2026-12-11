"use client";

import { useActionState } from "react";
import { decideAssetRequest, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function AssetRequestDecision({ id }: { id: string }) {
  // One form per decision: the choice travels in a hidden field, not in the clicked button.
  const [approveState, approveAction, approvePending] = useActionState(decideAssetRequest, initialState);
  const [rejectState, rejectAction, rejectPending] = useActionState(decideAssetRequest, initialState);
  const isPending = approvePending || rejectPending;
  const error = [approveState, rejectState].find((state) => state.status === "error")?.message;

  return (
    <>
      <div className="form-actions">
        <form action={approveAction}>
          <input type="hidden" name="id" value={id} />
          <input type="hidden" name="decision" value="approve" />
          <button type="submit" className="btn btn-primary btn-sm" disabled={isPending}>
            {approvePending ? "Approving…" : "Approve"}
          </button>
        </form>
        <form action={rejectAction}>
          <input type="hidden" name="id" value={id} />
          <input type="hidden" name="decision" value="reject" />
          <button type="submit" className="btn btn-ghost btn-sm" disabled={isPending}>
            {rejectPending ? "Rejecting…" : "Reject"}
          </button>
        </form>
      </div>
      {error && <span role="alert" className="field-error">{error}</span>}
    </>
  );
}
