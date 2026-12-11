"use client";

import { useActionState } from "react";
import { submitReview, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function SubmitReviewForm({ reviewId }: { reviewId: string }) {
  const [state, formAction, isPending] = useActionState(submitReview, initialState);

  return (
    <form action={formAction} className="inline-form">
      <input type="hidden" name="id" value={reviewId} />
      <div className="form-row">
        <div>
          <label htmlFor={`rating-${reviewId}`}>Rating</label>
          <input id={`rating-${reviewId}`} name="rating" type="text" maxLength={100} placeholder="e.g. Exceeds Expectations" />
        </div>
      </div>
      <div>
        <label htmlFor={`comments-${reviewId}`}>Comments</label>
        <textarea id={`comments-${reviewId}`} name="comments" maxLength={4000} placeholder="Review feedback and observations" />
      </div>
      <button type="submit" className="btn btn-primary btn-sm" disabled={isPending}>
        {isPending ? "Submitting…" : "Submit review"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
