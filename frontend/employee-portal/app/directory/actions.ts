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

export async function updateEmployee(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  const jobTitle = normalize(formData.get("jobTitle"));
  const employmentType = normalize(formData.get("employmentType"));
  if (Boolean(jobTitle) !== Boolean(employmentType)) {
    return { status: "error", message: "Job title and employment type must be filled together." };
  }

  try {
    await apiClient.patch(`/api/v1/employees/${id}`, {
      firstName: normalize(formData.get("firstName")) || undefined,
      lastName: normalize(formData.get("lastName")) || undefined,
      email: normalize(formData.get("email")) || undefined,
      phone: normalize(formData.get("phone")) || undefined,
      status: normalize(formData.get("status")) || undefined,
      employment: jobTitle ? { jobTitle, employmentType } : undefined,
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not update employee." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath(`/directory/${id}`);
  revalidatePath("/directory");
  return { status: "success", message: "Employee updated." };
}

export async function createEmployee(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const employeeNumber = normalize(formData.get("employeeNumber"));
  const firstName = normalize(formData.get("firstName"));
  const lastName = normalize(formData.get("lastName"));
  const email = normalize(formData.get("email"));
  const phone = normalize(formData.get("phone"));
  const jobTitle = normalize(formData.get("jobTitle"));
  const employmentType = normalize(formData.get("employmentType"));
  const startDate = normalize(formData.get("startDate"));

  if (!employeeNumber || !firstName || !lastName || !email || !jobTitle || !employmentType || !startDate) {
    return { status: "error", message: "All required fields must be filled." };
  }

  try {
    await apiClient.post("/api/v1/employees", {
      employeeNumber,
      firstName,
      lastName,
      email,
      phone: phone || undefined,
      employment: { jobTitle, employmentType, startDate },
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not create employee." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/directory");
  return { status: "success", message: `Employee "${firstName} ${lastName}" created.` };
}
