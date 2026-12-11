"use client";

import { EmployeeSelect } from "@/components/EmployeePicker";
import { useActionState } from "react";
import { createWorkflowDefinition, startWorkflowInstance, type ActionState } from "./actions";
import type { WorkflowDefinition } from "@/lib/api/types";

const initialState: ActionState = { status: "idle" };

const REQUEST_TYPES = ["LEAVE", "WFH", "ATTENDANCE_REGULARIZATION", "EXPENSE", "ASSET_REQUEST", "DOCUMENT_REQUEST"];

export function CreateDefinitionForm() {
  const [state, action, pending] = useActionState(createWorkflowDefinition, initialState);

  return (
    <form action={action} className="form-stack">
      <label className="field">
        <span className="field-label">Request type</span>
        <select name="requestType" required className="field-input">
          <option value="">Select…</option>
          {REQUEST_TYPES.map((t) => (
            <option key={t} value={t}>{t.replace(/_/g, " ")}</option>
          ))}
        </select>
      </label>
      <label className="field">
        <span className="field-label">Version</span>
        <input name="definitionVersion" type="number" min={1} defaultValue={1} required className="field-input" />
      </label>
      <label className="field">
        <span className="field-label">Rules JSON</span>
        <textarea name="rulesJson" rows={4} defaultValue="{}" className="field-input" />
      </label>
      <button type="submit" className="btn btn-primary" disabled={pending}>
        {pending ? "Creating…" : "Create definition"}
      </button>
      {state.status !== "idle" && (
        <p role="alert" className={state.status === "error" ? "field-error" : "field-success"}>
          {state.message}
        </p>
      )}
    </form>
  );
}

export function StartInstanceForm({ definitions }: { definitions: WorkflowDefinition[] }) {
  const [state, action, pending] = useActionState(startWorkflowInstance, initialState);

  return (
    <form action={action} className="form-stack">
      <label className="field">
        <span className="field-label">Definition</span>
        <select name="definitionId" required className="field-input">
          <option value="">Select…</option>
          {definitions.map((d) => (
            <option key={d.id} value={d.id}>
              {d.requestType.replace(/_/g, " ")} v{d.definitionVersion}
            </option>
          ))}
        </select>
      </label>
      <label className="field">
        <span className="field-label">Subject type</span>
        <select name="subjectType" required className="field-input">
          <option value="">Select…</option>
          {REQUEST_TYPES.map((t) => (
            <option key={t} value={t}>{t.replace(/_/g, " ")}</option>
          ))}
        </select>
      </label>
      <label className="field">
        <span className="field-label">Request ID being approved</span>
        <input name="subjectRef" required className="field-input" placeholder="UUID of the subject entity" />
      </label>
      <label className="field">
        <span className="field-label">Requester</span>
        <EmployeeSelect name="requesterRef" required placeholder="Select the requester" />
      </label>
      <label className="field">
        <span className="field-label">Approvers (hold Ctrl to pick more than one)</span>
        <EmployeeSelect name="assigneeRefs" required multiple />
      </label>
      <label className="field">
        <span className="field-label">Due date (optional)</span>
        <input name="dueAt" type="datetime-local" className="field-input" />
      </label>
      <button type="submit" className="btn btn-primary" disabled={pending}>
        {pending ? "Starting…" : "Start workflow"}
      </button>
      {state.status !== "idle" && (
        <p role="alert" className={state.status === "error" ? "field-error" : "field-success"}>
          {state.message}
        </p>
      )}
    </form>
  );
}
