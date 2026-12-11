"use client";

import { useActionState } from "react";
import { finalizeAttendance, overrideAttendance, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

function Message({ state }: { state: ActionState }) {
  return (
    <p role="status" aria-live="polite">
      {state.status === "success" && <span className="field-success">{state.message}</span>}
      {state.status === "error" && <span className="field-error">{state.message}</span>}
    </p>
  );
}

export function FinalizeButton({ id }: { id: string }) {
  const [state, formAction, isPending] = useActionState(finalizeAttendance, initialState);

  return (
    <form action={formAction}>
      <input type="hidden" name="id" value={id} />
      <button type="submit" className="btn btn-primary btn-sm" disabled={isPending}>
        Finalize
      </button>
      <Message state={state} />
    </form>
  );
}

export function OverrideForm({ id }: { id: string }) {
  const [state, formAction, isPending] = useActionState(overrideAttendance, initialState);

  function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
    if (!window.confirm("This is a one-step exceptional override. The change is permanent and will be recorded in the audit log. Continue?")) {
      event.preventDefault();
    }
  }

  return (
    <details>
      <summary>Exceptional override</summary>
      <form action={formAction} onSubmit={handleSubmit} className="inline-form">
        <input type="hidden" name="id" value={id} />
        <div className="form-row">
          <div>
            <label htmlFor={`in-${id}`}>Correct check-in time</label>
            <input id={`in-${id}`} name="correctedCheckInAt" type="datetime-local" />
          </div>
          <div>
            <label htmlFor={`out-${id}`}>Correct check-out time</label>
            <input id={`out-${id}`} name="correctedCheckOutAt" type="datetime-local" />
          </div>
        </div>
        <div>
          <label htmlFor={`reason-${id}`}>Reason (required, kept in the audit log)</label>
          <textarea id={`reason-${id}`} name="reason" required maxLength={500} />
        </div>
        <button type="submit" className="btn btn-primary btn-sm" disabled={isPending}>
          {isPending ? "Saving…" : "Apply override"}
        </button>
        <Message state={state} />
      </form>
    </details>
  );
}
