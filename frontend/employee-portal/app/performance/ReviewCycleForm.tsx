"use client";

import { useActionState } from "react";
import { createReviewCycle, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function ReviewCycleForm() {
  const [state, formAction, isPending] = useActionState(createReviewCycle, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="cycle-name">Cycle name</label>
          <input id="cycle-name" name="name" type="text" required maxLength={160} placeholder="e.g. Q1 2027 Review" />
        </div>
        <div>
          <label htmlFor="cycle-startDate">Start date</label>
          <input id="cycle-startDate" name="startDate" type="date" required />
        </div>
        <div>
          <label htmlFor="cycle-endDate">End date</label>
          <input id="cycle-endDate" name="endDate" type="date" required />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create cycle"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
