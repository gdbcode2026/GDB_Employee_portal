"use client";

import { useActionState } from "react";
import { updatePhone, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function PhoneForm({ currentPhone }: { currentPhone: string | null }) {
  const [state, formAction, isPending] = useActionState(updatePhone, initialState);

  return (
    <form action={formAction} className="profile-form">
      <label htmlFor="phone">Phone number</label>
      <div className="field-with-action">
        <input id="phone" name="phone" type="tel" defaultValue={currentPhone ?? ""} autoComplete="tel" />
        <button type="submit" className="btn btn-primary" disabled={isPending}>
          {isPending ? "Saving…" : "Save phone"}
        </button>
      </div>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
