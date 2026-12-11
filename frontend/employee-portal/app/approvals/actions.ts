"use server";

import { revalidatePath } from "next/cache";
import { apiClient, ApiError } from "@/lib/api/client";
import { DECISION_KINDS, isDecisionKind, parseDecision } from "@/lib/approvals";

export interface ActionState {
  status: "idle" | "success" | "error";
  message?: string;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function text(value: FormDataEntryValue | null): string {
  return typeof value === "string" ? value.trim() : "";
}

/**
 * Approve or reject one request. The server decides whether the caller is allowed (direct manager, HR, Super Admin,
 * never the requester); this action only refuses malformed input before anything is sent.
 */
export async function decideRequest(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const kind = text(formData.get("kind"));
  const id = text(formData.get("id"));
  const decision = parseDecision(text(formData.get("decision")));
  if (!isDecisionKind(kind) || !UUID.test(id) || !decision) {
    return { status: "error", message: "That decision could not be understood." };
  }

  try {
    await apiClient.post(DECISION_KINDS[kind].path(id), { decision });
  } catch (error) {
    if (error instanceof ApiError) {
      if (error.status === 403) {
        return { status: "error", message: error.detail ?? "You are not allowed to decide this request." };
      }
      if (error.status === 404) {
        return { status: "error", message: "This request is no longer available to you." };
      }
      if (error.status === 409) {
        return { status: "error", message: "Someone else already decided this request. Refresh the page." };
      }
      return { status: "error", message: error.detail ?? error.title ?? "The decision could not be saved." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/approvals");
  revalidatePath("/leave");
  revalidatePath("/attendance");
  return {
    status: "success",
    message: `${DECISION_KINDS[kind].noun} ${decision === "APPROVED" ? "approved" : "rejected"}.`,
  };
}
