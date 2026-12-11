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

export async function createDepartment(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const name = normalize(formData.get("name"));
  const code = normalize(formData.get("code"));

  if (!name || !code) {
    return { status: "error", message: "Name and code are required." };
  }

  try {
    await apiClient.post("/api/v1/organization/departments", { name, code });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not create department." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/organization");
  return { status: "success", message: `Department "${name}" created.` };
}

export async function createTeam(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const departmentId = normalize(formData.get("departmentId"));
  const name = normalize(formData.get("name"));
  const code = normalize(formData.get("code"));

  if (!departmentId || !name || !code) {
    return { status: "error", message: "Department, name, and code are required." };
  }

  try {
    await apiClient.post("/api/v1/organization/teams", { departmentId, name, code });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not create team." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/organization");
  return { status: "success", message: `Team "${name}" created.` };
}

export async function createReportingRelation(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const employeeRef = normalize(formData.get("employeeRef"));
  const managerEmployeeRef = normalize(formData.get("managerEmployeeRef"));
  const effectiveStartDate = normalize(formData.get("effectiveStartDate"));

  if (!employeeRef || !managerEmployeeRef || !effectiveStartDate) {
    return { status: "error", message: "Employee, manager, and effective start date are required." };
  }

  try {
    await apiClient.post("/api/v1/organization/reporting-relations", {
      employeeRef,
      managerEmployeeRef,
      effectiveStartDate,
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not create reporting relation." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/organization");
  return { status: "success", message: "Reporting relation created." };
}

export async function updateOrgUnit(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const kind = normalize(formData.get("kind")) === "team" ? "teams" : "departments";
  const id = normalize(formData.get("id"));
  const name = normalize(formData.get("name"));
  const code = normalize(formData.get("code"));
  const status = normalize(formData.get("status"));
  if (!name || !code) {
    return { status: "error", message: "Name and code are required." };
  }
  try {
    await apiClient.patch(`/api/v1/organization/${kind}/${id}`, { name, code, status: status || undefined });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not save the change." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/organization");
  return { status: "success", message: "Saved." };
}

export async function endReportingRelation(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  const effectiveEndDate = normalize(formData.get("effectiveEndDate"));
  if (!effectiveEndDate) {
    return { status: "error", message: "End date is required." };
  }
  try {
    await apiClient.patch(`/api/v1/organization/reporting-relations/${id}`, { effectiveEndDate });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not end the reporting relation." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/organization");
  return { status: "success", message: "Saved." };
}
