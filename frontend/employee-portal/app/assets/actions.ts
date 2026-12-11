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

export async function createAsset(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const tag = normalize(formData.get("tag"));
  const type = normalize(formData.get("assetType"));
  const serial = normalize(formData.get("serial"));

  if (!tag || !type) {
    return { status: "error", message: "Asset tag and type are required." };
  }

  try {
    await apiClient.post("/api/v1/assets", { tag, type, serial: serial || undefined });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The asset could not be created." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/assets");
  return { status: "success", message: "Asset created." };
}

export async function assignAsset(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const assetId = normalize(formData.get("assetId"));
  const employeeRef = normalize(formData.get("employeeRef"));

  if (!assetId || !employeeRef) {
    return { status: "error", message: "Asset and employee are required." };
  }

  try {
    await apiClient.post(`/api/v1/assets/${assetId}/assignments`, { employeeRef });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The asset could not be assigned." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/assets");
  return { status: "success", message: "Asset assigned." };
}

export async function returnAsset(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const assignmentId = normalize(formData.get("assignmentId"));
  const conditionNotes = normalize(formData.get("conditionNotes"));

  if (!assignmentId) {
    return { status: "error", message: "Assignment ID is required." };
  }

  try {
    await apiClient.post(`/api/v1/assignments/${assignmentId}/return`, {
      conditionNotes: conditionNotes || undefined,
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The return could not be recorded." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/assets");
  return { status: "success", message: "Asset returned." };
}

export async function requestAsset(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const type = normalize(formData.get("type"));
  const justification = normalize(formData.get("justification"));

  if (!type) {
    return { status: "error", message: "Asset type is required." };
  }

  try {
    await apiClient.post("/api/v1/asset-requests", { type, justification: justification || undefined });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The request could not be submitted." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/assets");
  return { status: "success", message: "Request submitted. You can follow it under My requests." };
}

export async function decideAssetRequest(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  const decision = normalize(formData.get("decision"));

  if (!id || (decision !== "approve" && decision !== "reject")) {
    return { status: "error", message: "Request and decision are required." };
  }

  try {
    await apiClient.post(`/api/v1/asset-requests/${id}/${decision}`, {});
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The decision could not be saved." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/assets");
  return { status: "success", message: decision === "approve" ? "Request approved." : "Request rejected." };
}
