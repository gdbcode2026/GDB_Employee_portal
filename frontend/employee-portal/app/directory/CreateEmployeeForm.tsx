"use client";

import { useActionState } from "react";
import { createEmployee, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function CreateEmployeeForm() {
  const [state, formAction, isPending] = useActionState(createEmployee, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="emp-number">Employee number</label>
          <input id="emp-number" name="employeeNumber" type="text" required maxLength={64} placeholder="e.g. EMP-007" />
        </div>
        <div>
          <label htmlFor="emp-firstName">First name</label>
          <input id="emp-firstName" name="firstName" type="text" required maxLength={120} />
        </div>
        <div>
          <label htmlFor="emp-lastName">Last name</label>
          <input id="emp-lastName" name="lastName" type="text" required maxLength={120} />
        </div>
      </div>
      <div className="form-row">
        <div>
          <label htmlFor="emp-email">Email</label>
          <input id="emp-email" name="email" type="email" required maxLength={255} />
        </div>
        <div>
          <label htmlFor="emp-phone">Phone</label>
          <input id="emp-phone" name="phone" type="tel" maxLength={32} />
        </div>
      </div>
      <div className="form-row">
        <div>
          <label htmlFor="emp-jobTitle">Job title</label>
          <input id="emp-jobTitle" name="jobTitle" type="text" required maxLength={160} placeholder="e.g. Software Engineer" />
        </div>
        <div>
          <label htmlFor="emp-employmentType">Employment type</label>
          <select id="emp-employmentType" name="employmentType" required>
            <option value="">Select type</option>
            <option value="FULL_TIME">Full Time</option>
            <option value="PART_TIME">Part Time</option>
            <option value="CONTRACT">Contract</option>
            <option value="INTERN">Intern</option>
          </select>
        </div>
        <div>
          <label htmlFor="emp-startDate">Start date</label>
          <input id="emp-startDate" name="startDate" type="date" required />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create Employee"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
