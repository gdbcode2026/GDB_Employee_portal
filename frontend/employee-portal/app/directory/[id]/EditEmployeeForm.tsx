"use client";

import { useActionState } from "react";
import type { EmployeeResponse } from "@/lib/api/types";
import { updateEmployee, type ActionState } from "../actions";

const initialState: ActionState = { status: "idle" };

export function EditEmployeeForm({ employee }: { employee: EmployeeResponse }) {
  const [state, formAction, pending] = useActionState(updateEmployee, initialState);

  return (
    <form action={formAction} className="form-grid">
      <input type="hidden" name="id" value={employee.id} />
      <label>
        First name
        <input name="firstName" required maxLength={120} defaultValue={employee.firstName} />
      </label>
      <label>
        Last name
        <input name="lastName" required maxLength={120} defaultValue={employee.lastName} />
      </label>
      <label>
        Email
        <input name="email" type="email" required maxLength={255} defaultValue={employee.email} />
      </label>
      <label>
        Phone
        <input name="phone" type="tel" maxLength={32} defaultValue={employee.phone ?? ""} />
      </label>
      <label>
        Status
        <select name="status" key={employee.status} defaultValue={employee.status}>
          <option value="ACTIVE">Active</option>
          <option value="INACTIVE">Inactive</option>
        </select>
      </label>
      <label>
        Job title
        <input name="jobTitle" maxLength={160} defaultValue={employee.employment?.jobTitle ?? ""} />
      </label>
      <label>
        Employment type
        <select name="employmentType" key={employee.employment?.employmentType ?? ""} defaultValue={employee.employment?.employmentType ?? ""}>
          <option value="">Not set</option>
          <option value="FULL_TIME">Full Time</option>
          <option value="PART_TIME">Part Time</option>
          <option value="CONTRACT">Contract</option>
          <option value="INTERN">Intern</option>
        </select>
      </label>
      <div>
        <button type="submit" className="btn btn-primary" disabled={pending}>
          {pending ? "Saving…" : "Save changes"}
        </button>
      </div>
      {state.status === "error" && <span role="alert" className="field-error">{state.message}</span>}
      {state.status === "success" && <span className="field-success">{state.message}</span>}
    </form>
  );
}
