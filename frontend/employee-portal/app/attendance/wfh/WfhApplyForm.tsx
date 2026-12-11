"use client";

import { useActionState } from "react";
import { submitWfhRequest, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function WfhApplyForm() {
  const [state, formAction, isPending] = useActionState(submitWfhRequest, initialState);

  const today = new Date().toLocaleDateString("en-CA");

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="wfh-startDate">Start date</label>
          <input id="wfh-startDate" name="startDate" type="date" required min={today} />
        </div>
        <div>
          <label htmlFor="wfh-endDate">End date</label>
          <input id="wfh-endDate" name="endDate" type="date" required min={today} />
        </div>
      </div>
      <div>
        <label htmlFor="wfh-reason">Reason</label>
        <textarea id="wfh-reason" name="reason" required maxLength={500} placeholder="Why do you need to work from home?" />
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Submitting…" : "Submit request"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
