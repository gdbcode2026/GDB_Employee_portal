"use client";

import { useActionState } from "react";
import type { ReviewCycle } from "@/lib/api/types";
import { updateReviewCycle, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function EditCycleForm({ cycle }: { cycle: ReviewCycle }) {
  const [state, formAction, pending] = useActionState(updateReviewCycle, initialState);

  return (
    <form action={formAction} className="form-grid">
      <input type="hidden" name="id" value={cycle.id} />
      <label>
        Name
        <input name="name" required defaultValue={cycle.name} />
      </label>
      <label>
        Start
        <input name="startDate" type="date" required defaultValue={cycle.startDate} />
      </label>
      <label>
        End
        <input name="endDate" type="date" required defaultValue={cycle.endDate} />
      </label>
      <label>
        Status
        <select name="status" key={cycle.status} defaultValue={cycle.status}>
          <option value="ACTIVE">Active</option>
          <option value="CLOSED">Closed</option>
        </select>
      </label>
      <div>
        <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
          {pending ? "Saving…" : "Save"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}
