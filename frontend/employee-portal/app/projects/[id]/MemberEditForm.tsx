"use client";

import { useActionState } from "react";
import type { ProjectMember } from "@/lib/api/types";
import { updateMember, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

export function MemberEditForm({ projectId, member }: { projectId: string; member: ProjectMember }) {
  const [state, formAction, pending] = useActionState(updateMember, initialState);

  return (
    <form action={formAction} style={{ display: "flex", gap: "0.4rem", flexWrap: "wrap" }}>
      <input type="hidden" name="projectId" value={projectId} />
      <input type="hidden" name="memberId" value={member.id} />
      <select name="role" aria-label="Role" key={member.role} defaultValue={member.role}>
        <option value="MEMBER">Member</option>
        <option value="LEAD">Lead</option>
      </select>
      <select name="status" aria-label="Status" key={member.status} defaultValue={member.status}>
        <option value="ACTIVE">Active</option>
        <option value="REMOVED">Removed</option>
      </select>
      <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
        {pending ? "Saving…" : "Save"}
      </button>
      {state.status === "error" && <span role="alert" className="field-error">{state.message}</span>}
      {state.status === "success" && <span className="field-success">{state.message}</span>}
    </form>
  );
}
