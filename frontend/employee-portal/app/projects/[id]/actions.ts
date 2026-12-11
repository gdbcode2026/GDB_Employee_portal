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

export async function createTask(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const projectId = normalize(formData.get("projectId"));
  const title = normalize(formData.get("title"));
  const description = normalize(formData.get("description"));
  const priority = normalize(formData.get("priority"));
  const dueDate = normalize(formData.get("dueDate"));

  if (!projectId || !title) {
    return { status: "error", message: "Task title is required." };
  }

  try {
    await apiClient.post(`/api/v1/projects/${projectId}/tasks`, {
      title,
      description: description || undefined,
      priority: priority || "MEDIUM",
      assigneeRef: normalize(formData.get("assigneeRef")) || undefined,
      dueDate: dueDate || undefined,
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The task could not be created." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath(`/projects/${projectId}`);
  return { status: "success", message: "Task created." };
}

export async function addMember(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const projectId = normalize(formData.get("projectId"));
  const employeeRef = normalize(formData.get("employeeRef"));
  const role = normalize(formData.get("role"));

  if (!projectId || !employeeRef) {
    return { status: "error", message: "Employee ID is required." };
  }

  try {
    await apiClient.post(`/api/v1/projects/${projectId}/members`, {
      employeeRef,
      role: role || "MEMBER",
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not add member." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath(`/projects/${projectId}`);
  return { status: "success", message: "Member added." };
}

export async function updateMember(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const projectId = normalize(formData.get("projectId"));
  const memberId = normalize(formData.get("memberId"));
  const role = normalize(formData.get("role"));
  const status = normalize(formData.get("status"));
  try {
    await apiClient.patch(`/api/v1/projects/${projectId}/members/${memberId}`, { role, status });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not update member." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath(`/projects/${projectId}`);
  return { status: "success", message: "Saved." };
}

export async function updateTaskStatus(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const taskId = normalize(formData.get("taskId"));
  const status = normalize(formData.get("status"));
  const projectId = normalize(formData.get("projectId"));

  if (!taskId || !status) {
    return { status: "error", message: "Task and status are required." };
  }

  try {
    await apiClient.patch(`/api/v1/tasks/${taskId}`, { status });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The task could not be updated." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath(`/projects/${projectId}`);
  revalidatePath("/projects");
  return { status: "success", message: `Task updated to ${status}.` };
}

export async function updateProject(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const projectId = normalize(formData.get("projectId"));
  const name = normalize(formData.get("name"));
  const status = normalize(formData.get("status"));
  if (!name) {
    return { status: "error", message: "Project name is required." };
  }
  try {
    await apiClient.patch(`/api/v1/projects/${projectId}`, { name, status });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not save the project." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath(`/projects/${projectId}`);
  return { status: "success", message: "Saved." };
}

export async function assignTask(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const projectId = normalize(formData.get("projectId"));
  const taskId = normalize(formData.get("taskId"));
  const assigneeRef = normalize(formData.get("assigneeRef"));
  if (!assigneeRef) {
    return { status: "error", message: "Employee ID is required." };
  }
  try {
    await apiClient.patch(`/api/v1/tasks/${taskId}`, { assigneeRef });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not assign the task." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath(`/projects/${projectId}`);
  return { status: "success", message: "Saved." };
}
