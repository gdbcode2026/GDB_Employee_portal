"use server";

import { revalidatePath } from "next/cache";
import { apiClient, ApiError } from "@/lib/api/client";
import { halfDayDateError, parseDayPart } from "@/lib/leave";

export interface ActionState {
  status: "idle" | "success" | "error";
  message?: string;
}

function normalize(value: FormDataEntryValue | null): string {
  return typeof value === "string" ? value.trim() : "";
}

export async function applyForLeave(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const leaveTypeId = normalize(formData.get("leaveTypeId"));
  const startDate = normalize(formData.get("startDate"));
  const endDate = normalize(formData.get("endDate"));
  const reason = normalize(formData.get("reason"));
  const dayPart = parseDayPart(normalize(formData.get("dayPart")));

  if (!leaveTypeId || !startDate || !endDate) {
    return { status: "error", message: "Leave type, start date, and end date are required." };
  }

  const dateError = halfDayDateError(dayPart, startDate, endDate);
  if (dateError) {
    return { status: "error", message: dateError };
  }

  try {
    await apiClient.post("/api/v1/leave/requests", {
      leaveTypeId,
      startDate,
      endDate,
      reason: reason || undefined,
      dayPart,
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The leave request could not be submitted." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/leave");
  return { status: "success", message: "Leave request submitted." };
}

export async function allocateLeaveBalance(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const employeeRef = normalize(formData.get("employeeRef"));
  const leaveTypeId = normalize(formData.get("leaveTypeId"));
  const periodYear = normalize(formData.get("periodYear"));
  const allocated = normalize(formData.get("allocated"));

  if (!employeeRef || !leaveTypeId || !periodYear || !allocated) {
    return { status: "error", message: "All fields are required." };
  }

  try {
    await apiClient.post("/api/v1/leave/balances", {
      employeeRef,
      leaveTypeId,
      periodYear: Number.parseInt(periodYear, 10),
      allocated: Number.parseFloat(allocated),
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The balance could not be allocated." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/leave");
  return { status: "success", message: "Leave balance allocated." };
}

export async function adjustLeaveBalance(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  const allocated = normalize(formData.get("allocated"));
  if (!allocated) {
    return { status: "error", message: "Enter the allocated days." };
  }
  try {
    await apiClient.patch(`/api/v1/leave/balances/${id}`, { allocated: Number.parseFloat(allocated) });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The balance could not be adjusted." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/leave");
  return { status: "success", message: "Saved." };
}

export async function cancelLeaveRequest(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/leave/requests/${id}/cancel`, {});
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The request could not be cancelled." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/leave");
  return { status: "success", message: "Leave request cancelled." };
}
