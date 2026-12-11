import { apiClient, ApiError } from "@/lib/api/client";
import type { Policy } from "@/lib/api/types";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { StatCard } from "@/components/StatCard";
import { StatusBadge } from "@/components/StatusBadge";
import { EmptyState } from "@/components/EmptyState";
import { UnavailableNotice } from "@/components/UnavailableNotice";
import { Icon } from "@/components/icons";
import { formatDate } from "@/lib/format";
import { getCurrentSession } from "@/lib/auth/session";
import { CreatePolicyForm, PublishPolicyButton, UploadDocumentForm } from "./PolicyAdminForms";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try {
    return await promise;
  } catch {
    return null;
  }
}

export default async function DocumentsPage() {
  let policies: Policy[];
  try {
    policies = await apiClient.get<Policy[]>("/api/v1/policies");
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section aria-labelledby="documents-heading">
          <PageHeader title="Documents & Policies" />
          <AuthRequiredNotice />
        </section>
      );
    }
    throw error;
  }

  const session = await safe(getCurrentSession());
  const canPublish = session?.permissions?.includes("policy.publish") ?? false;
  const canUpload = session?.permissions?.includes("document.upload.self") ?? false;
  const published = policies.filter((policy) => policy.status === "PUBLISHED");
  const drafts = policies.filter((policy) => policy.status === "DRAFT");

  return (
    <section aria-labelledby="documents-heading">
      <PageHeader title="Documents & Policies" description="Company policies and your personal documents." />

      <div className="card-grid grid-3">
        <StatCard label="Published policies" value={String(published.length)} icon="documents" />
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Company policies</h2>
        </div>
        {policies.length === 0 ? (
          <EmptyState message="No policies have been published yet." icon="documents" />
        ) : (
          <ul style={{ listStyle: "none", padding: 0, margin: 0 }}>
            {policies.map((policy) => (
              <li key={policy.id} className="list-row">
                <div className="list-row-main">
                  <span className="stat-icon">
                    <Icon name="documents" size={16} />
                  </span>
                  <div>
                    <div className="list-row-title">{policy.title}</div>
                    <div className="list-row-sub">Updated {formatDate(policy.updatedAt)}</div>
                  </div>
                </div>
                <div className="list-row-end">
                  <StatusBadge status={policy.status} />
                </div>
              </li>
            ))}
          </ul>
        )}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>My documents</h2>
        </div>
        {canUpload && <UploadDocumentForm />}
        <UnavailableNotice
          title="Personal document listing is not yet available"
          message="You can upload files here, but there is no way to list them yet. Keep the document ID shown after an upload."
        />
      </div>

      {canPublish && drafts.length > 0 && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Draft policies (admin)</h2>
          </div>
          <table className="data-table">
            <thead>
              <tr>
                <th>Title</th>
                <th>Updated</th>
                <th>Status</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {drafts.map((policy) => (
                <tr key={policy.id}>
                  <td>{policy.title}</td>
                  <td>{formatDate(policy.updatedAt)}</td>
                  <td><StatusBadge status={policy.status} /></td>
                  <td><PublishPolicyButton id={policy.id} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {canPublish && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Create a policy</h2>
          </div>
          <CreatePolicyForm canUpload={canUpload} />
        </div>
      )}
    </section>
  );
}
