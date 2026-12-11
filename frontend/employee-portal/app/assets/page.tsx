import { apiClient, ApiError } from "@/lib/api/client";
import { EmployeeOptionsProvider } from "@/components/EmployeePicker";
import { employeeName, loadEmployeeOptions } from "@/lib/employees";
import { formatDate } from "@/lib/format";
import type { Asset, AssetRequest, PageResponse } from "@/lib/api/types";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { StatCard } from "@/components/StatCard";
import { StatusBadge } from "@/components/StatusBadge";
import { EmptyState } from "@/components/EmptyState";
import { Icon } from "@/components/icons";
import { AssetRequestForm } from "./AssetRequestForm";
import { AssetRequestDecision } from "./AssetRequestDecision";
import { CreateAssetForm, AssignAssetForm, ReturnAssetForm } from "./AssetAdminForms";
import { getCurrentSession } from "@/lib/auth/session";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try {
    return await promise;
  } catch {
    return null;
  }
}

export default async function AssetsPage() {
  let assets: Asset[];
  try {
    assets = await apiClient.get<Asset[]>("/api/v1/assets/me");
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section aria-labelledby="assets-heading">
          <PageHeader title="Assets" />
          <AuthRequiredNotice />
        </section>
      );
    }
    throw error;
  }

  const session = await safe(getCurrentSession());
  const canManage = session?.permissions?.includes("asset.manage") ?? false;

  const canAssign = session?.permissions?.includes("asset.assign") ?? false;
  const allAssets = session?.permissions?.includes("asset.read.all")
    ? await safe(apiClient.get<PageResponse<Asset>>("/api/v1/assets?size=200"))
    : null;

  const employees = canAssign ? await loadEmployeeOptions() : null;
  const openAssignments = canAssign
    ? await safe(apiClient.get<{ id: string; assetId: string; employeeRef: string; assignedAt: string }[]>("/api/v1/assignments"))
    : null;
  const pendingRequests = canAssign ? await safe(apiClient.get<AssetRequest[]>("/api/v1/asset-requests")) : null;
  const myRequests = session?.permissions?.includes("asset.request.self")
    ? await safe(apiClient.get<AssetRequest[]>("/api/v1/asset-requests/me"))
    : null;
  const assetById = new Map((allAssets?.items ?? []).map((asset) => [asset.id, asset]));
  const describe = (assetId: string) => {
    const asset = assetById.get(assetId);
    return asset ? `${asset.tag} · ${asset.type}` : assetId;
  };
  const availableAssets =
    allAssets?.items.filter((asset) => asset.status === "AVAILABLE").map((asset) => ({ id: asset.id, label: describe(asset.id) })) ?? null;
  const assignmentChoices =
    openAssignments?.map((assignment) => ({
      id: assignment.id,
      label: `${describe(assignment.assetId)} · ${employeeName(employees, assignment.employeeRef)} · since ${formatDate(assignment.assignedAt)}`,
    })) ?? null;

  return (
    <EmployeeOptionsProvider options={employees}>
    <section aria-labelledby="assets-heading">
      <PageHeader title="Assets" description="Equipment currently assigned to you." />

      <div className="card-grid grid-3">
        <StatCard label="Assigned to you" value={String(assets.length)} icon="assets" />
        {allAssets && <StatCard label="Total assets" value={String(allAssets.page.total)} icon="assets" />}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Your assets</h2>
        </div>
        {assets.length === 0 ? (
          <EmptyState message="No assets are currently assigned to you." icon="assets" />
        ) : (
          <ul style={{ listStyle: "none", padding: 0, margin: 0 }}>
            {assets.map((asset) => (
              <li key={asset.id} className="list-row">
                <div className="list-row-main">
                  <span className="stat-icon">
                    <Icon name="assets" size={16} />
                  </span>
                  <div>
                    <div className="list-row-title">{asset.type}</div>
                    <div className="list-row-sub">
                      {asset.tag} {asset.serial ? `· ${asset.serial}` : ""}
                    </div>
                  </div>
                </div>
                <div className="list-row-end">
                  <StatusBadge status={asset.status} />
                </div>
              </li>
            ))}
          </ul>
        )}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Request an asset</h2>
        </div>
        <AssetRequestForm />
      </div>

      {myRequests && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>My requests</h2>
          </div>
          {myRequests.length === 0 ? (
            <EmptyState message="You have not requested any assets." icon="assets" />
          ) : (
            <table className="data-table">
              <thead>
                <tr>
                  <th>Asset type</th>
                  <th>Justification</th>
                  <th>Requested</th>
                  <th>Status</th>
                </tr>
              </thead>
              <tbody>
                {myRequests.map((request) => (
                  <tr key={request.id}>
                    <td>{request.type}</td>
                    <td>{request.justification ?? "—"}</td>
                    <td>{formatDate(request.createdAt)}</td>
                    <td><StatusBadge status={request.status} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      {canAssign && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Pending asset requests</h2>
          </div>
          {pendingRequests === null ? (
            <p className="field-error">Asset requests could not be loaded.</p>
          ) : pendingRequests.length === 0 ? (
            <EmptyState message="No requests are waiting for a decision." icon="assets" />
          ) : (
            <table className="data-table">
              <thead>
                <tr>
                  <th>Employee</th>
                  <th>Asset type</th>
                  <th>Justification</th>
                  <th>Requested</th>
                  <th>Decision</th>
                </tr>
              </thead>
              <tbody>
                {pendingRequests.map((request) => (
                  <tr key={request.id}>
                    <td>{employeeName(employees, request.employeeRef)}</td>
                    <td>{request.type}</td>
                    <td>{request.justification ?? "—"}</td>
                    <td>{formatDate(request.createdAt)}</td>
                    <td><AssetRequestDecision id={request.id} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      {allAssets && (
          <div className="card" style={{ marginTop: "1.25rem" }}>
            <div className="card-header">
              <h2>All assets (admin)</h2>
            </div>
            {allAssets.items.length === 0 ? (
              <EmptyState message="No assets in the system." icon="assets" />
            ) : (
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Tag</th>
                    <th>Type</th>
                    <th>Serial</th>
                    <th>Status</th>
                  </tr>
                </thead>
                <tbody>
                  {allAssets.items.map((asset) => (
                    <tr key={asset.id}>
                      <td>{asset.tag}</td>
                      <td>{asset.type}</td>
                      <td>{asset.serial ?? "—"}</td>
                      <td><StatusBadge status={asset.status} /></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
      )}

      {canManage && (
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Register a new asset</h2>
          </div>
          <CreateAssetForm />
        </div>
      )}

      {canAssign && (
        <>
        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Assign an asset</h2>
          </div>
          <AssignAssetForm assets={availableAssets} />
        </div>

        <div className="card" style={{ marginTop: "1.25rem" }}>
          <div className="card-header">
            <h2>Record a return</h2>
          </div>
          <ReturnAssetForm assignments={assignmentChoices} />
        </div>
        </>
      )}
    </section>
    </EmployeeOptionsProvider>
  );
}
