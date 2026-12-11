"use client";

import { useActionState } from "react";
import { submitCorrection, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function CorrectionForm() {
  const [state, formAction, isPending] = useActionState(submitCorrection, initialState);

  return (
    <form action={formAction} className="inline-form" id="correct">
      <div className="form-row">
        <div>
          <label htmlFor="correctionWorkDate">Finalized work date</label>
          <input id="correctionWorkDate" name="workDate" type="date" required />
        </div>
        <div>
          <label htmlFor="proposedCheckInAt">Correct check-in time</label>
          <input id="proposedCheckInAt" name="proposedCheckInAt" type="datetime-local" />
        </div>
        <div>
          <label htmlFor="proposedCheckOutAt">Correct check-out time</label>
          <input id="proposedCheckOutAt" name="proposedCheckOutAt" type="datetime-local" />
        </div>
      </div>
      <div>
        <label htmlFor="correctionReason">Reason</label>
        <textarea id="correctionReason" name="reason" required maxLength={500} />
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Submitting…" : "Request correction"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
