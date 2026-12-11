import { apiClient, ApiError } from "@/lib/api/client";
import { EmployeeOptionsProvider } from "@/components/EmployeePicker";
import { loadEmployeeOptions } from "@/lib/employees";
import type { Goal, PageResponse, PerformanceReview, ReviewCycle } from "@/lib/api/types";
import { AuthRequiredNotice } from "@/components/AuthRequiredNotice";
import { PageHeader } from "@/components/PageHeader";
import { StatCard } from "@/components/StatCard";
import { StatusBadge } from "@/components/StatusBadge";
import { EmptyState } from "@/components/EmptyState";
import { Icon } from "@/components/icons";
import { formatDate } from "@/lib/format";
import { GoalForm } from "./GoalForm";
import { GoalStatusControl } from "./GoalStatusControl";
import { ReviewCycleForm } from "./ReviewCycleForm";
import { EditCycleForm } from "./EditCycleForm";
import { CreateReviewForm } from "./CreateReviewForm";
import { SubmitReviewForm } from "./SubmitReviewForm";
import { getCurrentSession } from "@/lib/auth/session";

async function safe<T>(promise: Promise<T>): Promise<T | null> {
  try {
    return await promise;
  } catch {
    return null;
  }
}

export default async function PerformancePage() {
  let goals: PageResponse<Goal>;
  try {
    goals = await apiClient.get<PageResponse<Goal>>("/api/v1/performance/goals?size=25");
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return (
        <section aria-labelledby="performance-heading">
          <PageHeader title="Performance" />
          <AuthRequiredNotice />
        </section>
      );
    }
    throw error;
  }

  const [reviews, cycles, session] = await Promise.all([
    safe(apiClient.get<PageResponse<PerformanceReview>>("/api/v1/performance/reviews?size=10")),
    safe(apiClient.get<ReviewCycle[]>("/api/v1/performance/cycles")),
    safe(getCurrentSession()),
  ]);

  const permissions = session?.permissions ?? [];
  const canManage = permissions.includes("performance.manage");
  const canReview = canManage || permissions.includes("performance.review.submit.team");

  const openGoals = goals.items.filter((goal) => goal.status === "OPEN" || goal.status === "IN_PROGRESS");
  const completedGoals = goals.items.filter((goal) => goal.status === "COMPLETED");
  const draftReviews = (reviews?.items ?? []).filter((r) => r.status === "DRAFT");

  const employees = canReview ? await loadEmployeeOptions() : null;

  return (
    <EmployeeOptionsProvider options={employees}>
    <section aria-labelledby="performance-heading">
      <PageHeader title="Performance" description="Track your goals and review history." />

      <div className="card-grid grid-3">
        <StatCard label="Active goals" value={String(openGoals.length)} icon="target" />
        <StatCard label="Completed goals" value={String(completedGoals.length)} icon="checkCircle" />
        <StatCard label="Reviews on file" value={reviews ? String(reviews.items.length) : "Unavailable"} icon="performance" />
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Your goals</h2>
        </div>
        {goals.items.length === 0 ? (
          <EmptyState message="No goals set yet." icon="target" />
        ) : (
          <ul style={{ listStyle: "none", padding: 0, margin: 0 }}>
            {goals.items.map((goal) => (
              <li key={goal.id} className="list-row">
                <div className="list-row-main">
                  <span className="stat-icon">
                    <Icon name="target" size={16} />
                  </span>
                  <div>
                    <div className="list-row-title">{goal.title}</div>
                    {goal.target && <div className="list-row-sub">Target: {goal.target}</div>}
                  </div>
                </div>
                <div className="list-row-end" style={{ display: "flex", alignItems: "center", gap: "0.6rem" }}>
                  <StatusBadge status={goal.status} />
                  <GoalStatusControl id={goal.id} status={goal.status} />
                </div>
              </li>
            ))}
          </ul>
        )}
        <h3 style={{ marginTop: "1.5rem" }}>Add a goal</h3>
        <GoalForm />
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Review cycles</h2>
        </div>
        {!cycles || cycles.length === 0 ? (
          <EmptyState message="No review cycles created yet." icon="calendar" />
        ) : (
          <table className="data-table">
            <thead>
              <tr>
                <th>Name</th>
                <th>Start</th>
                <th>End</th>
                <th>Status</th>
                {canManage && <th />}
              </tr>
            </thead>
            <tbody>
              {cycles.map((cycle) => (
                <tr key={cycle.id}>
                  <td>{cycle.name}</td>
                  <td>{formatDate(cycle.startDate)}</td>
                  <td>{formatDate(cycle.endDate)}</td>
                  <td><StatusBadge status={cycle.status} /></td>
                  {canManage && (
                    <td>
                      <details>
                        <summary>Edit</summary>
                        <EditCycleForm cycle={cycle} />
                      </details>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {canManage && (
          <>
            <h3 style={{ marginTop: "1.5rem" }}>Create a review cycle</h3>
            <ReviewCycleForm />
          </>
        )}
      </div>

      <div className="card" style={{ marginTop: "1.25rem" }}>
        <div className="card-header">
          <h2>Reviews</h2>
        </div>
        {!reviews || reviews.items.length === 0 ? (
          <EmptyState message="No performance reviews on file yet." icon="performance" />
        ) : (
          <>
            <table className="data-table">
              <thead>
                <tr>
                  <th>Cycle</th>
                  <th>Rating</th>
                  <th>Status</th>
                  <th>Submitted</th>
                </tr>
              </thead>
              <tbody>
                {reviews.items.map((review) => (
                  <tr key={review.id}>
                    <td>{cycles?.find((c) => c.id === review.cycleId)?.name ?? review.cycleId}</td>
                    <td>{review.rating ?? "—"}</td>
                    <td><StatusBadge status={review.status} /></td>
                    <td>{formatDate(review.submittedAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
            {draftReviews.length > 0 && (
              <>
                <h3 style={{ marginTop: "1.5rem" }}>Submit a draft review</h3>
                {draftReviews.map((review) => (
                  <div key={review.id} style={{ marginBottom: "1rem" }}>
                    <p className="muted" style={{ marginBottom: "0.5rem" }}>
                      Review for cycle: {cycles?.find((c) => c.id === review.cycleId)?.name ?? review.cycleId}
                    </p>
                    <SubmitReviewForm reviewId={review.id} />
                  </div>
                ))}
              </>
            )}
          </>
        )}
        {canReview && cycles && cycles.length > 0 && (
          <>
            <h3 style={{ marginTop: "1.5rem" }}>Create a review</h3>
            <CreateReviewForm cycles={cycles} />
          </>
        )}
      </div>
    </section>
    </EmployeeOptionsProvider>
  );
}
