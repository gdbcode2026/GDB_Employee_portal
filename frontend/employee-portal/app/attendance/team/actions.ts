"use server";

import { revalidatePath } from "next/cache";
import { apiClient, ApiError } from "@/lib/api/client";

export interface ActionState {
  status: "idle" | "success" | "error";
  message?: string;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function text(value: FormDataEntryValue | null): string {
  return typeof value === "string" ? value.trim() : "";
}

function failure(error: unknown, fallback: string): ActionState {
  if (error instanceof ApiError) {
    return { status: "error", message: error.detail ?? error.title ?? fallback };
  }
  return { status: "error", message: "Something went wrong. Please try again." };
}

function done(message: string): ActionState {
  revalidatePath("/attendance");
  revalidatePath("/attendance/team");
  return { status: "success", message };
}

export async function finalizeAttendance(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = text(formData.get("id"));
  if (!UUID.test(id)) {
    return { status: "error", message: "That attendance day could not be understood." };
  }
  try {
    await apiClient.post(`/api/v1/attendance/${id}/finalize`, {});
  } catch (error) {
    return failure(error, "The day could not be finalized.");
  }
  return done("Finalized.");
}

/** Super Admin's exceptional override. The reason is mandatory and is kept in the audit log. */
export async function overrideAttendance(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = text(formData.get("id"));
  const reason = text(formData.get("reason"));
  const checkIn = text(formData.get("correctedCheckInAt"));
  const checkOut = text(formData.get("correctedCheckOutAt"));
  if (!UUID.test(id)) {
    return { status: "error", message: "That attendance day could not be understood." };
  }
  if (!reason) {
    return { status: "error", message: "A reason is required." };
  }
  if (!checkIn && !checkOut) {
    return { status: "error", message: "Enter the correct check-in time, check-out time, or both." };
  }
  try {
    await apiClient.post(`/api/v1/attendance/${id}/override`, {
      reason,
      correctedCheckInAt: checkIn ? new Date(checkIn).toISOString() : undefined,
      correctedCheckOutAt: checkOut ? new Date(checkOut).toISOString() : undefined,
    });
  } catch (error) {
    return failure(error, "The override could not be saved.");
  }
  return done("Override saved and recorded in the audit log.");
}
