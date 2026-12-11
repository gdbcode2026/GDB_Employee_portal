"use client";

import { EmployeeSelect } from "@/components/EmployeePicker";
import { useActionState } from "react";
import { addMember, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function AddMemberForm({ projectId }: { projectId: string }) {
  const [state, action, pending] = useActionState(addMember, initialState);

  return (
    <form action={action} className="form-grid">
      <input type="hidden" name="projectId" value={projectId} />
      <label className="field">
        <span className="field-label">Employee</span>
        <EmployeeSelect name="employeeRef" required />
      </label>
      <label className="field">
        <span className="field-label">Role</span>
        <select name="role" className="input">
          <option value="MEMBER">Member</option>
          <option value="LEAD">Lead</option>
        </select>
      </label>
      <div className="form-actions">
        <button type="submit" className="btn btn-primary btn-sm" disabled={pending}>
          {pending ? "Adding..." : "Add member"}
        </button>
      </div>
      {state.status === "success" && <p className="field-success">{state.message}</p>}
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
    </form>
  );
}
