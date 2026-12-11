"use client";

import { EmployeeSelect } from "@/components/EmployeePicker";
import { useActionState } from "react";
import { createAsset, assignAsset, returnAsset, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

type Choice = { id: string; label: string };

function ChoiceSelect({ choices, placeholder, ...props }: { id: string; name: string; choices: Choice[] | null; placeholder: string }) {
  if (!choices) return <input {...props} type="text" required placeholder="ID" />;
  return (
    <select {...props} required defaultValue="">
      <option value="">{placeholder}</option>
      {choices.map((choice) => (
        <option key={choice.id} value={choice.id}>
          {choice.label}
        </option>
      ))}
    </select>
  );
}

export function CreateAssetForm() {
  const [state, formAction, isPending] = useActionState(createAsset, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="admin-tag">Asset tag</label>
          <input id="admin-tag" name="tag" type="text" required maxLength={64} placeholder="e.g. LAP-0042" />
        </div>
        <div>
          <label htmlFor="admin-assetType">Type</label>
          <input id="admin-assetType" name="assetType" type="text" required maxLength={120} placeholder="e.g. Laptop" />
        </div>
        <div>
          <label htmlFor="admin-serial">Serial number</label>
          <input id="admin-serial" name="serial" type="text" maxLength={120} placeholder="Optional" />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create asset"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}

export function ReturnAssetForm({ assignments }: { assignments: Choice[] | null }) {
  const [state, formAction, isPending] = useActionState(returnAsset, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="return-assignmentId">Assigned asset</label>
          <ChoiceSelect id="return-assignmentId" name="assignmentId" choices={assignments} placeholder="Select what is being returned" />
        </div>
        <div>
          <label htmlFor="return-conditionNotes">Condition notes</label>
          <input id="return-conditionNotes" name="conditionNotes" type="text" maxLength={2000} placeholder="Optional" />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Recording…" : "Record return"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}

export function AssignAssetForm({ assets }: { assets: Choice[] | null }) {
  const [state, formAction, isPending] = useActionState(assignAsset, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="assign-assetId">Asset</label>
          <ChoiceSelect id="assign-assetId" name="assetId" choices={assets} placeholder="Select an available asset" />
        </div>
        <div>
          <label htmlFor="assign-employeeRef">Employee</label>
          <EmployeeSelect id="assign-employeeRef" name="employeeRef" required />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Assigning…" : "Assign asset"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}
