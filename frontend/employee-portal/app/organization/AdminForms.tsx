"use client";

import { EmployeeSelect } from "@/components/EmployeePicker";
import { useActionState } from "react";
import { createDepartment, createTeam, createReportingRelation, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function CreateDepartmentForm() {
  const [state, formAction, isPending] = useActionState(createDepartment, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="dept-name">Department name</label>
          <input id="dept-name" name="name" type="text" required maxLength={160} placeholder="e.g. Engineering" />
        </div>
        <div>
          <label htmlFor="dept-code">Code</label>
          <input id="dept-code" name="code" type="text" required maxLength={64} placeholder="e.g. ENG" />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create Department"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}

export function CreateTeamForm({ departments }: { departments: { id: string; name: string }[] }) {
  const [state, formAction, isPending] = useActionState(createTeam, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="team-dept">Department</label>
          <select id="team-dept" name="departmentId" required>
            <option value="">Select department</option>
            {departments.map((dept) => (
              <option key={dept.id} value={dept.id}>{dept.name}</option>
            ))}
          </select>
        </div>
        <div>
          <label htmlFor="team-name">Team name</label>
          <input id="team-name" name="name" type="text" required maxLength={160} placeholder="e.g. Backend" />
        </div>
        <div>
          <label htmlFor="team-code">Code</label>
          <input id="team-code" name="code" type="text" required maxLength={64} placeholder="e.g. BE" />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create Team"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}

export function CreateReportingRelationForm() {
  const [state, formAction, isPending] = useActionState(createReportingRelation, initialState);
  const today = new Date().toLocaleDateString("en-CA");

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="rr-employee">Employee</label>
          <EmployeeSelect id="rr-employee" name="employeeRef" required />
        </div>
        <div>
          <label htmlFor="rr-manager">Manager</label>
          <EmployeeSelect id="rr-manager" name="managerEmployeeRef" required placeholder="Select a manager" />
        </div>
        <div>
          <label htmlFor="rr-start">Effective from</label>
          <input id="rr-start" name="effectiveStartDate" type="date" required defaultValue={today} />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create Reporting Relation"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
