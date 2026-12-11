"use client";

import { useActionState } from "react";
import { createProject, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function CreateProjectForm() {
  const [state, formAction, isPending] = useActionState(createProject, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="project-code">Code</label>
          <input id="project-code" name="code" type="text" required maxLength={64} placeholder="e.g. PROJ-01" />
        </div>
        <div>
          <label htmlFor="project-name">Name</label>
          <input id="project-name" name="name" type="text" required maxLength={160} placeholder="e.g. Portal Redesign" />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create project"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
