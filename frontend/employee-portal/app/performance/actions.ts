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

export async function createGoal(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const title = normalize(formData.get("title"));
  const description = normalize(formData.get("description"));
  const target = normalize(formData.get("target"));

  if (!title) {
    return { status: "error", message: "A title is required." };
  }

  try {
    await apiClient.post("/api/v1/performance/goals", {
      title,
      description: description || undefined,
      target: target || undefined,
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The goal could not be created." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/performance");
  return { status: "success", message: "Goal created." };
}

export async function createReviewCycle(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const name = normalize(formData.get("name"));
  const startDate = normalize(formData.get("startDate"));
  const endDate = normalize(formData.get("endDate"));

  if (!name || !startDate || !endDate) {
    return { status: "error", message: "Name, start date, and end date are required." };
  }

  try {
    await apiClient.post("/api/v1/performance/cycles", { name, startDate, endDate });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The review cycle could not be created." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/performance");
  return { status: "success", message: "Review cycle created." };
}

export async function createReview(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const cycleId = normalize(formData.get("cycleId"));
  const employeeRef = normalize(formData.get("employeeRef"));
  const reviewerRef = normalize(formData.get("reviewerRef"));

  if (!cycleId || !employeeRef || !reviewerRef) {
    return { status: "error", message: "Cycle, employee, and reviewer are required." };
  }

  try {
    await apiClient.post("/api/v1/performance/reviews", { cycleId, employeeRef, reviewerRef });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The review could not be created." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/performance");
  return { status: "success", message: "Review created." };
}

export async function submitReview(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  const rating = normalize(formData.get("rating"));
  const comments = normalize(formData.get("comments"));

  if (!id) {
    return { status: "error", message: "Review ID is missing." };
  }

  try {
    await apiClient.post(`/api/v1/performance/reviews/${id}/submit`, {
      rating: rating || undefined,
      comments: comments || undefined,
    });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The review could not be submitted." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/performance");
  return { status: "success", message: "Review submitted." };
}

export async function updateGoalStatus(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  const status = normalize(formData.get("status"));

  try {
    await apiClient.patch(`/api/v1/performance/goals/${id}`, { status });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The goal could not be updated." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/performance");
  return { status: "success", message: "Goal updated." };
}

export async function updateReviewCycle(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = formData.get("id");
  const name = String(formData.get("name") ?? "").trim();
  const startDate = String(formData.get("startDate") ?? "");
  const endDate = String(formData.get("endDate") ?? "");
  const status = String(formData.get("status") ?? "");
  if (!name || !startDate || !endDate) {
    return { status: "error", message: "Name, start date, and end date are required." };
  }
  try {
    await apiClient.patch(`/api/v1/performance/cycles/${id}`, { name, startDate, endDate, status });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "Could not save the review cycle." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/performance");
  return { status: "success", message: "Saved." };
}
