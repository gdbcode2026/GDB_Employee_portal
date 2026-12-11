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

export async function createProject(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const code = normalize(formData.get("code"));
  const name = normalize(formData.get("name"));

  if (!code || !name) {
    return { status: "error", message: "Project code and name are required." };
  }

  try {
    await apiClient.post("/api/v1/projects", { code, name });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The project could not be created." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/projects");
  return { status: "success", message: "Project created." };
}
