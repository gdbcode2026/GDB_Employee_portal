# RBAC and Resource Authorization

The following matrix defines high-level intent, not final HR policy. Exact permissions must be converted into named capabilities and approved by GDB.

| Role | Baseline access |
|---|---|
| Employee | Own profile, requests, attendance, documents, expenses, assigned assets/tasks, permitted directory data |
| Team Lead | Employee access plus team task/project coordination and explicitly delegated approvals |
| Manager | Team-scoped people data, approvals, performance inputs, and reports permitted by policy |
| HR | Employee lifecycle, organization/leave data, approved HR documents and HR workflows |
| Finance | Expense reimbursement and payroll functions granted by policy |
| Admin | Operational configuration and non-super-admin administration |
| Super Admin | Break-glass/system administration, tightly audited and least-used |

## Rules

- Roles grant capabilities; they do not automatically grant every record in a domain.
- A request must satisfy both role/capability and resource scope: self, delegated team, organization scope, or explicit assignment.
- Manager/team scope is derived from Organization, not a client-provided employee ID. Resolving
  that scope requires only `organization.scope.read` - a narrow capability limited to the
  `GET /organization/reporting-relations/scope/{managerEmployeeRef}` resolver endpoint. It does
  not grant `organization.read`/`organization.manage` and must never be substituted for them:
  department/team CRUD, the organization chart, and the full reporting-relations list stay
  denied to a caller holding only `organization.scope.read`.
- Finance, HR, and Admin access to payroll is explicit and audited. Employees can access only their own payslips.
- Payroll approval is a distinct capability from payroll processing: the identity that processed/initiated a payroll run must not also approve, reject, or finalize that same run, even when that identity holds both `payroll.process` and `payroll.approve` — enforced at the resource level (comparing the acting identity to the run's recorded initiator), not by permission grant alone. See `docs/PAYROLL_REQUIREMENTS.md` Section J.
- Deny by default. Permission changes, impersonation/break-glass actions, exports, and sensitive document downloads require enhanced audit logging.

## Permission catalogue and role mapping

Permission names are stable capabilities. Core vocabulary: `employee.read.self/team/all`, `employee.update.self/all`; `organization.read/manage`, `organization.scope.read`; `attendance.read.self/team/all`, `attendance.create.self`, `attendance.finalize.team/all`, `attendance.regularize.self/approve.team/approve.all`, `attendance.override.all`, `attendance.policy.manage` (reserved), `wfh.create.self/approve.team/approve.all`; `leave.read.self/team/all`, `leave.create.self`, `leave.cancel.self`, `leave.approve.team/all`; `payroll.read.self/all`, `payroll.process`, `payroll.approve`, `payslip.read.self/all`; `expense.read.self/team/all`, `expense.create.self`, `expense.update.self`, `expense.submit.self`, `expense.approve.team/all`, `expense.reimburse`; `project.read/manage`, `task.manage.self/team`; `performance.read.self/team/all`, `performance.goal.manage.self`, `performance.review.submit.team`, `performance.manage`; `document.read.self/team/all`, `document.upload.self`, `document.manage`, `policy.publish`; `asset.read.self/all`, `asset.request.self`, `asset.manage`, `asset.assign`; `workflow.read.self/team/all`, `workflow.decide.assigned`, `workflow.manage`; `notification.read.self/manage`; `audit.read`; `report.read.self/team/all`, `report.export`; `identity.manage`, `role.manage`, `system.admin`, `breakglass.use`.

| Role | Granted permissions, always limited by resource rules |
|---|---|
| Employee | Own profile, attendance/WFH/leave/expense/document/asset request records; own payslip, notifications, goals and assigned tasks. |
| Team Lead | Employee permissions plus team read, task coordination, and only approval permissions when chosen by a configured workflow. |
| Manager | Employee permissions plus team employee/attendance/leave/expense/performance/report permissions, team approvals, and `organization.scope.read` (team-scope resolution only - not `organization.read`/`manage`). |
| HR | Employee read/update all, organization management as approved, leave all/approval, WFH approval (organization-wide), HR document/policy/workflow/performance/report permissions. Payroll needs separately granted payroll permission. |
| Finance | Expense all/approval/reimbursement and payroll/payslip all/process plus finance reporting; no default HR-profile write. |
| Admin | Identity/role/operational configuration permissions; no automatic HR or payroll data access. |
| Super Admin | All permissions, including time-bound `breakglass.use`; dual control and enhanced audit required. |

`self` maps token subject to employee reference. `team` is confirmed from Organization's current reporting graph—not a caller-supplied team ID, via the on-behalf-of `organization.scope.read` call described above. `all` requires the named capability and a documented purpose for sensitive records. Workflow decisions require both task assignment/delegation validity and `workflow.decide.assigned`. Field masking/minimal response shapes apply to emergency contacts, payroll, reviews, receipts, document classifications, audit metadata, and exports.

`payroll.process` (create/calculate/process a payroll run) and `payroll.approve` (approve/reject/finalize a payroll run) are distinct capabilities — a maker/checker split — detailed in `docs/PAYROLL_REQUIREMENTS.md` Sections J and P. Which of HR and Finance is granted each is **PENDING_GDB_APPROVAL**; this document does not assign that split, and Admin receives neither automatically, consistent with the existing rule that Admin has "no automatic HR or payroll data access."

## Attendance and leave decision rules

Nobody can approve, finalize, correct or override their own leave, regularization, work-from-home or attendance record. This applies to every role, including HR and Super Admin.

| Action | Who | Permission |
|---|---|---|
| Approve leave | Direct reporting manager (not a skip-level manager) | `leave.approve.team` |
| Approve leave organization-wide | HR; Super Admin. HR leave needs another HR approver or a Super Admin; Super Admin leave needs another Super Admin and otherwise stays pending on the Needs escalation list | `leave.approve.all` |
| View attendance organization-wide | HR; Super Admin | `attendance.read.all` |
| Approve a WFH request | Manager for the reporting team; HR and Super Admin organization-wide | `wfh.approve.team/all` |
| Approve a regularization | Manager for the reporting team; HR and Super Admin organization-wide | `attendance.regularize.approve.team/all` |
| Approve a correction to a finalized day | Direct reporting manager; HR and Super Admin organization-wide | `attendance.regularize.approve.team/all` |
| Finalize attendance | Manager for the reporting team; HR and Super Admin organization-wide | `attendance.finalize.team/all` |
| Exceptional override of a finalized day | Super Admin only | `attendance.override.all` |
| Attendance policy management | Nobody. The name is reserved; no API exists | `attendance.policy.manage` |

A finalized day is never edited or deleted directly; the database refuses it. It changes only through an approved correction or an exceptional override. Both keep the original values permanently, publish `attendance.correction-approved.v1` so Payroll can flag affected finalized runs (Payroll never recalculates automatically), and an override additionally requires a reason and publishes the audit event `attendance.override-applied.v1`.
