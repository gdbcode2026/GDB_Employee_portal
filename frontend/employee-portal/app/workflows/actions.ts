"use server";

import { revalidatePath } from "next/cache";
import { apiClient, ApiError } from "@/lib/api/client";

export interface ActionState {
  status: "idle" | "success" | "error";
  message?: string;
}

function normalize(value: FormDataEntryValue | null): string {
  return typeof value === "string" ? value.trim() : "";
}

export async function createWorkflowDefinition(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const requestType = normalize(formData.get("requestType"));
  const version = Number.parseInt(normalize(formData.get("definitionVersion")) || "0", 10);
  const rulesRaw = normalize(formData.get("rulesJson"));

  if (!requestType) return { status: "error", message: "Request type is required." };
  if (!version || version < 1) return { status: "error", message: "Version must be at least 1." };

  let rulesJson: Record<string, unknown>;
  try {
    rulesJson = JSON.parse(rulesRaw || "{}");
  } catch {
    return { status: "error", message: "Rules JSON is not valid JSON." };
  }

  try {
    await apiClient.post("/api/v1/workflows/definitions", { requestType, definitionVersion: version, rulesJson });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not create definition." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/workflows");
  return { status: "success", message: "Workflow definition created." };
}

export async function startWorkflowInstance(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const definitionId = normalize(formData.get("definitionId"));
  const subjectType = normalize(formData.get("subjectType"));
  const subjectRef = normalize(formData.get("subjectRef"));
  const requesterRef = normalize(formData.get("requesterRef"));
  const dueAt = normalize(formData.get("dueAt")) || null;

  if (!definitionId || !subjectType || !subjectRef || !requesterRef) {
    return { status: "error", message: "All fields except due date are required." };
  }
  const assigneeRefs = formData.getAll("assigneeRefs").flatMap((value) => normalize(value).split(",")).map((ref) => ref.trim()).filter(Boolean);
  if (assigneeRefs.length === 0) {
    return { status: "error", message: "At least one assignee is required." };
  }

  try {
    await apiClient.post("/api/v1/workflows", {
      definitionId,
      subjectType,
      subjectRef,
      requesterRef,
      assigneeRefs,
      dueAt: dueAt ? new Date(dueAt).toISOString() : null,
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not start workflow." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/workflows");
  return { status: "success", message: "Workflow instance started." };
}

export async function cancelWorkflowInstance(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/workflows/${id}/cancel`, {});
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not cancel workflow." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/workflows");
  return { status: "success", message: "Workflow cancelled." };
}

export async function decideTask(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const instanceId = normalize(formData.get("instanceId"));
  const taskId = normalize(formData.get("taskId"));
  const decision = normalize(formData.get("decision"));
  const comment = normalize(formData.get("comment")) || null;

  if (!decision) return { status: "error", message: "Decision is required." };

  try {
    await apiClient.post(`/api/v1/workflows/${instanceId}/tasks/${taskId}/decisions`, { decision, comment });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not submit decision." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/workflows");
  return { status: "success", message: `Task ${decision.toLowerCase()}.` };
}

export async function delegateTask(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const instanceId = normalize(formData.get("instanceId"));
  const taskId = normalize(formData.get("taskId"));
  const delegateRef = normalize(formData.get("delegateRef"));
  const endsAt = normalize(formData.get("endsAt"));

  if (!delegateRef) return { status: "error", message: "Delegate employee ID is required." };
  if (!endsAt) return { status: "error", message: "End date is required." };

  try {
    await apiClient.post(`/api/v1/workflows/${instanceId}/tasks/${taskId}/delegations`, {
      delegateRef,
      endsAt: new Date(endsAt).toISOString(),
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not delegate task." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/workflows");
  return { status: "success", message: "Task delegated." };
}
