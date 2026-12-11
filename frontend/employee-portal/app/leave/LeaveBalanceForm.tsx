"use client";

import { EmployeeSelect } from "@/components/EmployeePicker";
import { useActionState } from "react";
import { allocateLeaveBalance, type ActionState } from "./actions";
import type { LeaveType } from "@/lib/api/types";

const initialState: ActionState = { status: "idle" };

export function LeaveBalanceForm({ leaveTypes }: { leaveTypes: LeaveType[] }) {
  const [state, formAction, isPending] = useActionState(allocateLeaveBalance, initialState);
  const currentYear = new Date().getFullYear();

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="bal-employeeRef">Employee</label>
          <EmployeeSelect id="bal-employeeRef" name="employeeRef" required />
        </div>
        <div>
          <label htmlFor="bal-leaveTypeId">Leave type</label>
          <select id="bal-leaveTypeId" name="leaveTypeId" required>
            <option value="">Select...</option>
            {leaveTypes.map((type) => (
              <option key={type.id} value={type.id}>{type.name}</option>
            ))}
          </select>
        </div>
        <div>
          <label htmlFor="bal-periodYear">Year</label>
          <input id="bal-periodYear" name="periodYear" type="number" required min={2000} defaultValue={currentYear} />
        </div>
        <div>
          <label htmlFor="bal-allocated">Days</label>
          <input id="bal-allocated" name="allocated" type="number" required min={0} step="0.5" placeholder="e.g. 12" />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Allocating…" : "Allocate balance"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
