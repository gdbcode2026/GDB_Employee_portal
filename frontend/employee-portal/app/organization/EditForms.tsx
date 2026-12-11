"use client";

import { useActionState } from "react";
import { updateOrgUnit, endReportingRelation, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function EditOrgUnitForm({ kind, unit }: { kind: "department" | "team"; unit: { id: string; name: string; code: string } }) {
  const [state, formAction, pending] = useActionState(updateOrgUnit, initialState);

  return (
    <form action={formAction} className="form-grid">
      <input type="hidden" name="kind" value={kind} />
      <input type="hidden" name="id" value={unit.id} />
      <label>
        Name
        <input name="name" required defaultValue={unit.name} />
      </label>
      <label>
        Code
        <input name="code" required defaultValue={unit.code} />
      </label>
      <label>
        Status
        <select name="status">
          <option value="">Unchanged</option>
          <option value="ACTIVE">Active</option>
          <option value="INACTIVE">Inactive</option>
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

export function EndReportingRelationForm({ id }: { id: string }) {
  const [state, formAction, pending] = useActionState(endReportingRelation, initialState);

  return (
    <form action={formAction} className="form-grid">
      <input type="hidden" name="id" value={id} />
      <label>
        End date
        <input name="effectiveEndDate" type="date" required />
      </label>
      <div>
        <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
          {pending ? "Saving…" : "End reporting line"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}
