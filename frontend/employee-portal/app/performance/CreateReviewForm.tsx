"use client";

import { EmployeeSelect } from "@/components/EmployeePicker";
import { useActionState } from "react";
import { createReview, type ActionState } from "./actions";
import type { ReviewCycle } from "@/lib/api/types";

const initialState: ActionState = { status: "idle" };

export function CreateReviewForm({ cycles }: { cycles: ReviewCycle[] }) {
  const [state, formAction, isPending] = useActionState(createReview, initialState);

  const activeCycles = cycles.filter((c) => c.status === "ACTIVE");

  if (activeCycles.length === 0) {
    return <p className="muted">No active review cycles. Create a cycle first.</p>;
  }

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="review-cycleId">Review cycle</label>
          <select id="review-cycleId" name="cycleId" required>
            {activeCycles.map((cycle) => (
              <option key={cycle.id} value={cycle.id}>{cycle.name}</option>
            ))}
          </select>
        </div>
        <div>
          <label htmlFor="review-employeeRef">Employee</label>
          <EmployeeSelect id="review-employeeRef" name="employeeRef" required />
        </div>
        <div>
          <label htmlFor="review-reviewerRef">Reviewer</label>
          <EmployeeSelect id="review-reviewerRef" name="reviewerRef" required placeholder="Select a reviewer" />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create review"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
