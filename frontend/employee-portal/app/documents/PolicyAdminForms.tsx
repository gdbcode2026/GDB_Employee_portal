"use client";

import { useActionState } from "react";
import { createPolicy, publishPolicy, uploadDocument, type ActionState } from "./actions";

const initialState: ActionState = { status: "idle" };

const MAX_FILE_BYTES = 8 * 1024 * 1024;

function FileInput({ id }: { id: string }) {
  return (
    <input
      id={id}
      name="file"
      type="file"
      required
      onChange={(event) => {
        const size = event.target.files?.[0]?.size ?? 0;
        event.target.setCustomValidity(size > MAX_FILE_BYTES ? "The file must be 8 MB or smaller." : "");
        event.target.reportValidity();
      }}
    />
  );
}

export function UploadDocumentForm() {
  const [state, formAction, isPending] = useActionState(uploadDocument, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        <div>
          <label htmlFor="upload-file">File (up to 8 MB)</label>
          <FileInput id="upload-file" />
        </div>
        <div>
          <label htmlFor="upload-classification">Category</label>
          <input id="upload-classification" name="classification" type="text" maxLength={200} placeholder="Optional, e.g. ID proof" />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Uploading…" : "Upload"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}

export function CreatePolicyForm({ canUpload }: { canUpload: boolean }) {
  const [state, formAction, isPending] = useActionState(createPolicy, initialState);

  return (
    <form action={formAction} className="inline-form">
      <div className="form-row">
        {canUpload ? (
          <div>
            <label htmlFor="policy-file">Policy file (up to 8 MB)</label>
            <FileInput id="policy-file" />
          </div>
        ) : (
          <div>
            <label htmlFor="policy-documentId">Document ID</label>
            <input id="policy-documentId" name="documentId" type="text" required placeholder="ID of an uploaded document" />
          </div>
        )}
        <div>
          <label htmlFor="policy-title">Title</label>
          <input id="policy-title" name="title" type="text" required maxLength={200} placeholder="e.g. Remote Work Policy" />
        </div>
      </div>
      <button type="submit" className="btn btn-primary" disabled={isPending}>
        {isPending ? "Creating…" : "Create policy"}
      </button>
      <p role="status" aria-live="polite">
        {state.status === "success" && <span className="field-success">{state.message}</span>}
        {state.status === "error" && <span className="field-error">{state.message}</span>}
      </p>
    </form>
  );
}

export function PublishPolicyButton({ id }: { id: string }) {
  const [state, formAction, isPending] = useActionState(publishPolicy, initialState);

  return (
    <form action={formAction} style={{ display: "inline" }}>
      <input type="hidden" name="id" value={id} />
      <button type="submit" className="btn btn-primary btn-sm" disabled={isPending}>
        {isPending ? "Publishing…" : "Publish"}
      </button>
      {state.status === "error" && <span className="field-error">{state.message}</span>}
    </form>
  );
}
