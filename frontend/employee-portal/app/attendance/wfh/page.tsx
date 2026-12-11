import { apiClient, ApiError } from "@/lib/api/client";
import type { PageResponse, WfhRequest } from "@/lib/api/types";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { EmptyState } from "@/components/EmptyState";
import { StatusBadge } from "@/components/StatusBadge";
import { Pagination } from "@/components/Pagination";
import { formatDate } from "@/lib/format";
import { WfhApplyForm } from "./WfhApplyForm";
import Link from "next/link";

export default async function WfhPage({
  searchParams,
}: {
  searchParams: Promise<{ page?: string }>;
}) {
  const { page: pageParam } = await searchParams;
  const page = Number.parseInt(pageParam ?? "0", 10) || 0;

  let wfhRequests: PageResponse<WfhRequest>;
  try {
    wfhRequests = await apiClient.get<PageResponse<WfhRequest>>(
      `/api/v1/attendance/wfh-requests?page=${page}&size=15&sort=createdAt,desc`,
    );
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section aria-labelledby="wfh-heading">
          <PageHeader title="Work from Home" />
          <AuthRequiredNotice />
        </section>
      );
    }
    throw error;
  }

  return (
    <section aria-labelledby="wfh-heading">
      <PageHeader title="Work from Home" description="Request and track your work-from-home days." />

      <p>
        <Link href="/attendance">&larr; Back to Attendance</Link>
      </p>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Your WFH requests</h2>
        </div>
        {wfhRequests.items.length === 0 ? (
          <EmptyState message="No work-from-home requests yet." icon="calendar" />
        ) : (
          <>
            <table className="data-table">
              <thead>
                <tr>
                  <th>Start</th>
                  <th>End</th>
                  <th>Reason</th>
                  <th>Status</th>
                </tr>
              </thead>
              <tbody>
                {wfhRequests.items.map((request) => (
                  <tr key={request.id}>
                    <td>{formatDate(request.startDate)}</td>
                    <td>{formatDate(request.endDate)}</td>
                    <td>{request.reason}</td>
                    <td>
                      <StatusBadge status={request.status} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            <Pagination
              basePath="/attendance/wfh"
              currentPage={wfhRequests.page.number}
              pageSize={wfhRequests.page.size}
              total={wfhRequests.page.total}
            />
          </>
        )}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Apply for work from home</h2>
        </div>
        <WfhApplyForm />
      </div>
    </section>
  );
}
