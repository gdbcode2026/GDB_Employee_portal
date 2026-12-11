"use client";

import { useActionState, useState, startTransition, type FormEvent } from "react";
import type { EmployeeCompensation, PayComponent, PayrollPeriod, StatutoryProfile, StatutoryRule } from "@/lib/api/types";
import {
  createPeriod,
  createRun,
  createPayComponent,
  updatePayComponent,
  saveCompensation,
  saveStatutoryRule,
  activateStatutoryRule,
  deactivateStatutoryRule,
  upsertStatutoryProfile,
  resolveException,
  type ActionState,
} from "./actions";

const init: ActionState = { status: "idle" };

// React clears a form once its action finishes, which would put the old values back into an
// edit form whose rows are held in state. Submitting by hand keeps what was just saved on screen.
function keepValuesOnSave(formAction: (data: FormData) => void) {
  return (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    startTransition(() => formAction(data));
  };
}

export function CreatePeriodForm() {
  const [state, formAction, pending] = useActionState(createPeriod, init);
  const currentYear = new Date().getFullYear();
  return (
    <form action={formAction} className="form-grid">
      <div>
        <label htmlFor="period-year">Year</label>
        <input id="period-year" name="year" type="number" min={2000} defaultValue={currentYear} required />
      </div>
      <div>
        <label htmlFor="period-month">Month</label>
        <select id="period-month" name="month" required defaultValue={new Date().getMonth() + 1}>
          {Array.from({ length: 12 }, (_, i) => (
            <option key={i + 1} value={i + 1}>
              {new Date(2000, i).toLocaleString("en", { month: "long" })}
            </option>
          ))}
        </select>
      </div>
      <div>
        <label htmlFor="period-cutoff">Cut-off date (optional)</label>
        <input id="period-cutoff" name="cutOffDate" type="date" />
      </div>
      <div>
        <button type="submit" className="btn btn-primary" disabled={pending}>
          {pending ? "Creating…" : "Create period"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}

export function CreateRunForm({ periods }: { periods: PayrollPeriod[] }) {
  const [state, formAction, pending] = useActionState(createRun, init);
  return (
    <form action={formAction} className="form-grid">
      <div>
        <label htmlFor="run-period">Period</label>
        <select id="run-period" name="periodId" required>
          <option value="">Select a period</option>
          {periods.map((p) => (
            <option key={p.id} value={p.id}>
              {p.year}-{String(p.month).padStart(2, "0")} ({p.status})
            </option>
          ))}
        </select>
      </div>
      <div>
        <button type="submit" className="btn btn-primary" disabled={pending}>
          {pending ? "Creating…" : "Create run"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}

export function CreatePayComponentForm() {
  const [state, formAction, pending] = useActionState(createPayComponent, init);
  return (
    <form action={formAction} className="form-grid">
      <div>
        <label htmlFor="comp-code">Code</label>
        <input id="comp-code" name="code" type="text" maxLength={64} required placeholder="e.g. BASIC" />
      </div>
      <div>
        <label htmlFor="comp-name">Name</label>
        <input id="comp-name" name="name" type="text" maxLength={120} required placeholder="e.g. Basic Salary" />
      </div>
      <div>
        <label htmlFor="comp-type">Type</label>
        <select id="comp-type" name="type" required>
          <option value="EARNING">Earning</option>
          <option value="DEDUCTION">Deduction</option>
          <option value="EMPLOYER_CONTRIBUTION">Employer Contribution</option>
        </select>
      </div>
      <div>
        <button type="submit" className="btn btn-primary" disabled={pending}>
          {pending ? "Creating…" : "Create component"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}

export function PayComponentEditForm({ component }: { component: PayComponent }) {
  const [state, formAction, pending] = useActionState(updatePayComponent, init);
  return (
    <form action={formAction} style={{ display: "flex", gap: "0.4rem", flexWrap: "wrap" }}>
      <input type="hidden" name="id" value={component.id} />
      <input name="name" aria-label="Name" defaultValue={component.name} maxLength={120} required />
      <select name="active" aria-label="Active" key={String(component.active)} defaultValue={String(component.active)}>
        <option value="true">Active</option>
        <option value="false">Inactive</option>
      </select>
      <button type="submit" className="btn btn-ghost btn-sm" disabled={pending}>
        {pending ? "Saving…" : "Save"}
      </button>
      {state.status === "error" && <span role="alert" className="field-error">{state.message}</span>}
      {state.status === "success" && <span className="field-success">{state.message}</span>}
    </form>
  );
}

export function CompensationForm({
  components,
  employeeRef,
  existing,
}: {
  components: PayComponent[];
  employeeRef: string;
  existing?: EmployeeCompensation;
}) {
  const [state, formAction, pending] = useActionState(saveCompensation, init);
  const initialRows = existing
    ? existing.components.map((c, i) => ({
        key: i,
        ref: `${c.componentCode}|${c.componentType}`,
        amount: String(c.amount),
        proration: c.prorationPolicyCode ?? "",
        strategy: c.calculationStrategyCode ?? "",
      }))
    : [{ key: 0, ref: "", amount: "", proration: "", strategy: "" }];
  const [rows, setRows] = useState(initialRows);

  return (
    <form action={formAction} onSubmit={existing ? keepValuesOnSave(formAction) : undefined} className="form-grid">
      <input type="hidden" name="id" value={existing?.id ?? ""} />
      <input type="hidden" name="employeeRef" value={employeeRef} />
      <label>
        Effective from
        <input name="effectiveFrom" type="date" required defaultValue={existing?.effectiveFrom} />
      </label>
      <label>
        Effective to (optional)
        <input name="effectiveTo" type="date" defaultValue={existing?.effectiveTo ?? ""} />
      </label>
      {existing && (
        <label>
          Status
          <select name="status" key={existing.status} defaultValue={existing.status}>
            <option value="ACTIVE">Active</option>
            <option value="INACTIVE">Inactive</option>
          </select>
        </label>
      )}
      {rows.map((row) => (
        <div key={row.key} style={{ display: "flex", gap: "0.4rem", flexWrap: "wrap" }}>
          <select name="componentRef" aria-label="Pay component" required defaultValue={row.ref}>
            <option value="">Select component</option>
            {components.map((c) => (
              <option key={c.id} value={`${c.code}|${c.type}`}>
                {c.code} ({c.type})
              </option>
            ))}
          </select>
          <input name="componentAmount" aria-label="Amount" type="number" step="0.01" placeholder="Amount" required defaultValue={row.amount} />
          <input type="hidden" name="prorationPolicyCode" value={row.proration} />
          <input type="hidden" name="calculationStrategyCode" value={row.strategy} />
          {rows.length > 1 && (
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => setRows(rows.filter((r) => r.key !== row.key))}>
              Remove
            </button>
          )}
        </div>
      ))}
      <button
        type="button"
        className="btn btn-ghost btn-sm"
        onClick={() => setRows([...rows, { key: Math.max(...rows.map((r) => r.key)) + 1, ref: "", amount: "", proration: "", strategy: "" }])}
      >
        Add component line
      </button>
      <div>
        <button type="submit" className="btn btn-primary" disabled={pending}>
          {pending ? "Saving…" : existing ? "Save changes" : "Create compensation"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}

export function StatutoryRuleForm({ existing }: { existing?: StatutoryRule }) {
  const [state, formAction, pending] = useActionState(saveStatutoryRule, init);
  const [calculationType, setCalculationType] = useState<string>(existing?.calculationType ?? "FIXED_AMOUNT");
  const params = existing?.parameters;
  const savedBrackets = [...(params?.brackets ?? [])].sort((x, y) => x.order - y.order);
  const [brackets, setBrackets] = useState(() =>
    savedBrackets.length > 0 ? savedBrackets.map((b, i) => ({ key: i, ...b })) : [emptyBracket(0)],
  );
  const slabbed = calculationType === "SLAB_BASED" || calculationType === "PROGRESSIVE_TAX";
  const percentageBased = calculationType === "PERCENTAGE" || calculationType === "THRESHOLD_BASED";

  return (
    <form action={formAction} onSubmit={existing ? keepValuesOnSave(formAction) : undefined} className="form-grid">
      <input type="hidden" name="id" value={existing?.id ?? ""} />
      {!existing && (
        <>
          <label>
            Code
            <input name="code" maxLength={64} required placeholder="e.g. PF_EMPLOYEE" />
          </label>
          <label>
            Rule type
            <select name="ruleType" required>
              <option value="PF">PF</option>
              <option value="ESI">ESI</option>
              <option value="PROFESSIONAL_TAX">Professional Tax</option>
              <option value="TDS">TDS</option>
              <option value="OTHER">Other</option>
            </select>
          </label>
          <label>
            Jurisdiction (optional)
            <input name="jurisdiction" maxLength={64} />
          </label>
          <label>
            Tax regime (optional)
            <input name="taxRegime" maxLength={32} />
          </label>
        </>
      )}
      <label>
        Effective from
        <input name="effectiveFrom" type="date" required defaultValue={existing?.effectiveFrom} />
      </label>
      <label>
        Effective to (optional)
        <input name="effectiveTo" type="date" defaultValue={existing?.effectiveTo ?? ""} />
      </label>
      <label>
        Calculation type
        <select name="calculationType" value={calculationType} onChange={(e) => setCalculationType(e.target.value)}>
          <option value="FIXED_AMOUNT">Fixed Amount</option>
          <option value="PERCENTAGE">Percentage</option>
          <option value="THRESHOLD_BASED">Threshold Based</option>
          <option value="SLAB_BASED">Slab Based</option>
          <option value="PROGRESSIVE_TAX">Progressive Tax</option>
        </select>
      </label>
      {calculationType === "FIXED_AMOUNT" && (
        <label>
          Amount
          <input name="amount" type="number" step="0.01" min="0" required defaultValue={params?.amount ?? ""} />
        </label>
      )}
      {percentageBased && (
        <label>
          Percentage
          <input name="percentage" type="number" step="0.01" min="0" max="100" required defaultValue={params?.percentage ?? ""} />
        </label>
      )}
      {calculationType !== "FIXED_AMOUNT" && (
        <label>
          Wage basis component code (optional)
          <input name="wageBasisComponentCode" maxLength={64} defaultValue={params?.wageBasisComponentCode ?? ""} />
        </label>
      )}
      {percentageBased && (
        <>
          <label>
            Minimum wage (optional)
            <input name="minWage" type="number" step="0.01" min="0" defaultValue={params?.minWage ?? ""} />
          </label>
          <label>
            Maximum wage (optional)
            <input name="maxWage" type="number" step="0.01" min="0" defaultValue={params?.maxWage ?? ""} />
          </label>
          <label>
            Cap (optional)
            <input name="cap" type="number" step="0.01" min="0" defaultValue={params?.cap ?? ""} />
          </label>
        </>
      )}
      {slabbed && (
        <fieldset>
          <legend>Brackets (fill either fixed amount or percentage in each)</legend>
          {brackets.map((b) => (
            <div key={b.key} style={{ display: "flex", gap: "0.4rem", flexWrap: "wrap" }}>
              <input name="bracketLower" aria-label="From" type="number" step="0.01" min="0" placeholder="From" required defaultValue={b.lowerBound ?? ""} />
              <input name="bracketUpper" aria-label="To" type="number" step="0.01" placeholder="To (blank = no limit)" defaultValue={b.upperBound ?? ""} />
              <input name="bracketFixed" aria-label="Fixed amount" type="number" step="0.01" min="0" placeholder="Fixed amount" defaultValue={b.fixedAmount ?? ""} />
              <input name="bracketPercentage" aria-label="Percentage" type="number" step="0.01" min="0" max="100" placeholder="Percentage" defaultValue={b.percentage ?? ""} />
              {brackets.length > 1 && (
                <button type="button" className="btn btn-ghost btn-sm" onClick={() => setBrackets(brackets.filter((x) => x.key !== b.key))}>
                  Remove
                </button>
              )}
            </div>
          ))}
          <button type="button" className="btn btn-ghost btn-sm" onClick={() => setBrackets([...brackets, emptyBracket(Math.max(...brackets.map((x) => x.key)) + 1)])}>
            Add bracket
          </button>
        </fieldset>
      )}
      <div>
        <button type="submit" className="btn btn-primary" disabled={pending}>
          {pending ? "Saving…" : existing ? "Save draft" : "Create rule"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}

function emptyBracket(key: number) {
  return {
    key,
    order: key + 1,
    lowerBound: null as number | null,
    upperBound: null as number | null,
    fixedAmount: null as number | null,
    percentage: null as number | null,
  };
}

export function StatutoryRuleActions({ id, status }: { id: string; status: string }) {
  const [actState, actAction, actPending] = useActionState(activateStatutoryRule, init);
  const [deactState, deactAction, deactPending] = useActionState(deactivateStatutoryRule, init);

  if (status === "DRAFT") {
    return (
      <form action={actAction} style={{ display: "inline" }}>
        <input type="hidden" name="id" value={id} />
        <button type="submit" className="btn btn-primary btn-sm" disabled={actPending}>
          {actPending ? "Activating…" : "Activate"}
        </button>
        {actState.status === "error" && <span className="field-error">{actState.message}</span>}
      </form>
    );
  }
  if (status === "ACTIVE") {
    return (
      <form action={deactAction} style={{ display: "inline" }}>
        <input type="hidden" name="id" value={id} />
        <button type="submit" className="btn btn-ghost btn-sm" disabled={deactPending}>
          {deactPending ? "Deactivating…" : "Deactivate"}
        </button>
        {deactState.status === "error" && <span className="field-error">{deactState.message}</span>}
      </form>
    );
  }
  return null;
}

export function UpsertStatutoryProfileForm({ employeeRef, profile }: { employeeRef: string; profile: StatutoryProfile | null }) {
  const [state, formAction, pending] = useActionState(upsertStatutoryProfile, init);
  return (
    <form action={formAction} className="form-grid">
      <input type="hidden" name="employeeRef" value={employeeRef} />
      <fieldset>
        <legend>PF</legend>
        <div className="form-grid">
          <div>
            <label htmlFor="sp-pf-status">PF Status</label>
            <select id="sp-pf-status" name="pfStatus" key={profile?.pfStatus ?? "NOT_APPLICABLE"} defaultValue={profile?.pfStatus ?? "NOT_APPLICABLE"}>
              <option value="APPLICABLE">Applicable</option>
              <option value="NOT_APPLICABLE">Not Applicable</option>
              <option value="PENDING_VERIFICATION">Pending Verification</option>
            </select>
          </div>
          <div>
            <label htmlFor="sp-pf-uan">PF UAN</label>
            <input id="sp-pf-uan" name="pfUan" defaultValue={profile?.pfUan ?? ""} type="text" maxLength={32} />
          </div>
          <div>
            <label htmlFor="sp-pf-mid">PF Member ID</label>
            <input id="sp-pf-mid" name="pfMemberId" defaultValue={profile?.pfMemberId ?? ""} type="text" maxLength={32} />
          </div>
          <div>
            <label htmlFor="sp-pf-from">PF From</label>
            <input id="sp-pf-from" name="pfEffectiveFrom" defaultValue={profile?.pfEffectiveFrom ?? ""} type="date" />
          </div>
          <div>
            <label htmlFor="sp-pf-to">PF To</label>
            <input id="sp-pf-to" name="pfEffectiveTo" defaultValue={profile?.pfEffectiveTo ?? ""} type="date" />
          </div>
        </div>
      </fieldset>
      <fieldset>
        <legend>ESI</legend>
        <div className="form-grid">
          <div>
            <label htmlFor="sp-esi-status">ESI Status</label>
            <select id="sp-esi-status" name="esiStatus" key={profile?.esiStatus ?? "NOT_APPLICABLE"} defaultValue={profile?.esiStatus ?? "NOT_APPLICABLE"}>
              <option value="APPLICABLE">Applicable</option>
              <option value="NOT_APPLICABLE">Not Applicable</option>
              <option value="PENDING_VERIFICATION">Pending Verification</option>
            </select>
          </div>
          <div>
            <label htmlFor="sp-esi-id">ESI Identifier</label>
            <input id="sp-esi-id" name="esiIdentifier" defaultValue={profile?.esiIdentifier ?? ""} type="text" maxLength={32} />
          </div>
          <div>
            <label htmlFor="sp-esi-from">ESI From</label>
            <input id="sp-esi-from" name="esiEffectiveFrom" defaultValue={profile?.esiEffectiveFrom ?? ""} type="date" />
          </div>
          <div>
            <label htmlFor="sp-esi-to">ESI To</label>
            <input id="sp-esi-to" name="esiEffectiveTo" defaultValue={profile?.esiEffectiveTo ?? ""} type="date" />
          </div>
        </div>
      </fieldset>
      <fieldset>
        <legend>Professional Tax</legend>
        <div className="form-grid">
          <div>
            <label htmlFor="sp-pt-status">PT Status</label>
            <select id="sp-pt-status" name="ptStatus" key={profile?.ptStatus ?? "NOT_APPLICABLE"} defaultValue={profile?.ptStatus ?? "NOT_APPLICABLE"}>
              <option value="APPLICABLE">Applicable</option>
              <option value="NOT_APPLICABLE">Not Applicable</option>
              <option value="PENDING_VERIFICATION">Pending Verification</option>
            </select>
          </div>
          <div>
            <label htmlFor="sp-pt-juris">PT Jurisdiction</label>
            <input id="sp-pt-juris" name="ptJurisdiction" defaultValue={profile?.ptJurisdiction ?? ""} type="text" maxLength={64} />
          </div>
          <div>
            <label htmlFor="sp-pt-from">PT From</label>
            <input id="sp-pt-from" name="ptEffectiveFrom" defaultValue={profile?.ptEffectiveFrom ?? ""} type="date" />
          </div>
          <div>
            <label htmlFor="sp-pt-to">PT To</label>
            <input id="sp-pt-to" name="ptEffectiveTo" defaultValue={profile?.ptEffectiveTo ?? ""} type="date" />
          </div>
        </div>
      </fieldset>
      <div>
        <label htmlFor="sp-regime">Tax regime (optional)</label>
        <input id="sp-regime" name="taxRegime" defaultValue={profile?.taxRegime ?? ""} type="text" maxLength={32} placeholder="e.g. NEW or OLD" />
      </div>
      <div>
        <button type="submit" className="btn btn-primary" disabled={pending}>
          {pending ? "Saving…" : "Save profile"}
        </button>
      </div>
      {state.status === "error" && <p role="alert" className="field-error">{state.message}</p>}
      {state.status === "success" && <p className="field-success">{state.message}</p>}
    </form>
  );
}

export function ResolveExceptionButton({ id }: { id: string }) {
  const [state, formAction, pending] = useActionState(resolveException, init);
  return (
    <form action={formAction} style={{ display: "inline" }}>
      <input type="hidden" name="id" value={id} />
      <button type="submit" className="btn btn-primary btn-sm" disabled={pending}>
        {pending ? "Resolving…" : "Resolve"}
      </button>
      {state.status === "error" && <span className="field-error">{state.message}</span>}
    </form>
  );
}
