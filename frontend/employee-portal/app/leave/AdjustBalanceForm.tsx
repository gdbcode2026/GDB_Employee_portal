"use client";

import { useActionState } from "react";
import { adjustLeaveBalance, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function AdjustBalanceForm({ id, allocated }: { id: string; allocated: number }) {
  const [state, formAction, pending] = useActionState(adjustLeaveBalance, initialState);

  return (
    <form action={formAction} style={{ display: "flex", gap: "0.4rem", flexWrap: "wrap" }}>
      <input type="hidden" name="id" value={id} />
      <input name="allocated" aria-label="Allocated days" type="number" step="0.5" min="0" required defaultValue={allocated} />
      <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
        {pending ? "Saving…" : "Save"}
      </button>
      {state.status === "error" && <span role="alert" className="field-error">{state.message}</span>}
      {state.status === "success" && <span className="field-success">{state.message}</span>}
    </form>
  );
}
