"use server";

import { createHash } from "node:crypto";
import { revalidatePath } from "next/cache";
import { apiClient, ApiError } from "@/lib/api/client";

export interface ActionState {
  status: "idle" | "success" | "error";
  message?: string;
}

function normalize(value: FormDataEntryValue | null): string {
  return typeof value === "string" ? value.trim() : "";
}

/** Register the file, send its bytes, then ask the service to verify them. Returns the document ID. */
async function storeFile(file: File, classification: string | undefined): Promise<string> {
  const bytes = await file.arrayBuffer();
  const checksum = createHash("sha256").update(new Uint8Array(bytes)).digest("hex");
  const mimeType = file.type || "application/octet-stream";

  const { id } = await apiClient.post<{ id: string }>("/api/v1/documents/uploads", {
    classification,
    mimeType,
    sizeBytes: bytes.byteLength,
    checksum,
  });
  await apiClient.putBytes(`/api/v1/documents/uploads/${id}/content`, bytes, mimeType);
  const completed = await apiClient.post<{ status: string }>(`/api/v1/documents/uploads/${id}/complete`, { checksum });
  if (completed.status !== "AVAILABLE") {
    throw new ApiError(422, "The file failed verification and was quarantined. Please upload it again.");
  }
  return id;
}

function chosenFile(formData: FormData): File | null {
  const file = formData.get("file");
  return file instanceof File && file.size > 0 ? file : null;
}

export async function uploadDocument(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const file = chosenFile(formData);
  if (!file) {
    return { status: "error", message: "Choose a file that is not empty." };
  }

  let id: string;
  try {
    id = await storeFile(file, normalize(formData.get("classification")) || undefined);
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The file could not be uploaded." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  return { status: "success", message: `"${file.name}" uploaded. Document ID: ${id}` };
}

export async function createPolicy(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const file = chosenFile(formData);
  let documentId = normalize(formData.get("documentId"));
  const title = normalize(formData.get("title"));

  if ((!file && !documentId) || !title) {
    return { status: "error", message: "A file and a title are required." };
  }

  try {
    if (file) documentId = await storeFile(file, "POLICY");
    await apiClient.post("/api/v1/policies", { documentId, title });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The policy could not be created." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/documents");
  return { status: "success", message: "Policy created." };
}

export async function publishPolicy(_previous: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));

  if (!id) {
    return { status: "error", message: "Policy ID is required." };
  }

  try {
    await apiClient.patch(`/api/v1/policies/${id}`, { status: "PUBLISHED" });
  } catch (error) {
    if (error instanceof ApiError) {
      return { status: "error", message: error.detail ?? error.title ?? "The policy could not be published." };
    }
    return { status: "error", message: "Something went wrong. Please try again." };
  }
  revalidatePath("/documents");
  return { status: "success", message: "Policy published." };
}
