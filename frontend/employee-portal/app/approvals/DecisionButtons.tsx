"use client";

import { useActionState, useRef } from "react";
import { decideRequest, type ActionState } from "./actions";
import type { DecisionKind } from "@/lib/approvals";

const initialState: ActionState = { status: "idle" };

export function DecisionButtons({ kind, id }: { kind: DecisionKind; id: string }) {
  const [state, formAction, isPending] = useActionState(decideRequest, initialState);
  const decisionRef = useRef<HTMLInputElement>(null);

  function setDecision(value: string) {
    if (decisionRef.current) decisionRef.current.value = value;
  }

  return (
    <form action={formAction}>
      <input type="hidden" name="kind" value={kind} />
      <input type="hidden" name="id" value={id} />
      <input type="hidden" name="decision" ref={decisionRef} defaultValue="" />
      <div className="quick-actions">
        <button type="submit" onClick={() => setDecision("APPROVED")} className="btn btn-primary btn-sm" disabled={isPending}>
          Approve
        </button>
        <button type="submit" onClick={() => setDecision("REJECTED")} className="btn btn-ghost btn-sm" disabled={isPending}>
          Reject
        </button>
      </div>
      {state.status === "error" && (
        <p role="alert" className="field-error">
          {state.message}
        </p>
      )}
      {state.status === "success" && (
        <p role="status" className="field-success">
          {state.message}
        </p>
      )}
    </form>
  );
}
