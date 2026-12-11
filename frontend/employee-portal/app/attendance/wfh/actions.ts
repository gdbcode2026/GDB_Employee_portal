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

export async function submitWfhRequest(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const startDate = normalize(formData.get("startDate"));
  const endDate = normalize(formData.get("endDate"));
  const reason = normalize(formData.get("reason"));

  if (!startDate || !endDate || !reason) {
    return { status: "error", message: "Start date, end date, and reason are required." };
  }

  try {
    await apiClient.post("/api/v1/attendance/wfh-requests", {
      startDate,
      endDate,
      reason,
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The WFH request could not be submitted." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/attendance/wfh");
  return { status: "success", message: "Work-from-home request submitted." };
}
