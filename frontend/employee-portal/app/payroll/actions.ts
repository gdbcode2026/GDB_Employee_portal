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

function apiError(error: unknown, fallback: string): ActionState {
  if (error instanceof ApiError) {
    return { status: "error", message: error.detail ?? error.title ?? fallback };
  }
  return { status: "error", message: "Something went wrong. Please try again." };
}

// --- Payroll Periods ---

export async function createPeriod(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const year = Number.parseInt(normalize(formData.get("year")), 10);
  const month = Number.parseInt(normalize(formData.get("month")), 10);
  const cutOff = normalize(formData.get("cutOffDate"));
  if (!year || !month) return { status: "error", message: "Year and month are required." };
  try {
    await apiClient.post("/api/v1/payroll/periods", {
      year,
      month,
      cutOffDate: cutOff || null,
    });
  } catch (error) {
    return apiError(error, "Could not create payroll period.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: `Period ${year}-${String(month).padStart(2, "0")} created.` };
}

// --- Payroll Runs ---

export async function createRun(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const periodId = normalize(formData.get("periodId"));
  if (!periodId) return { status: "error", message: "Select a period." };
  try {
    await apiClient.post("/api/v1/payroll/runs", { periodId });
  } catch (error) {
    return apiError(error, "Could not create payroll run.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Payroll run created." };
}

export async function processRun(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/payroll/runs/${id}/process`, {});
  } catch (error) {
    return apiError(error, "Could not process run.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Run processing started." };
}

export async function submitRun(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/payroll/runs/${id}/submit`, {});
  } catch (error) {
    return apiError(error, "Could not submit run." );
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Run submitted for approval." };
}

export async function approveRun(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/payroll/runs/${id}/approve`, {});
  } catch (error) {
    return apiError(error, "Could not approve run.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Run approved." };
}

export async function rejectRun(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/payroll/runs/${id}/reject`, {});
  } catch (error) {
    return apiError(error, "Could not reject run.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Run rejected." };
}

export async function finalizeRun(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/payroll/runs/${id}/finalize`, {});
  } catch (error) {
    return apiError(error, "Could not finalize run.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Run finalized." };
}

export async function createAdjustment(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/payroll/runs/${id}/adjustments`, {});
  } catch (error) {
    return apiError(error, "Could not create adjustment run.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Adjustment run created." };
}

// --- Pay Components ---

export async function createPayComponent(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const code = normalize(formData.get("code"));
  const name = normalize(formData.get("name"));
  const type = normalize(formData.get("type"));
  if (!code || !name || !type) return { status: "error", message: "Code, name, and type are required." };
  try {
    await apiClient.post("/api/v1/payroll/pay-components", { code, name, type });
  } catch (error) {
    return apiError(error, "Could not create pay component.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: `Pay component "${code}" created.` };
}

export async function updatePayComponent(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  const name = normalize(formData.get("name"));
  const active = normalize(formData.get("active")) === "true";
  if (!name) return { status: "error", message: "Name is required." };
  try {
    await apiClient.patch(`/api/v1/payroll/pay-components/${id}`, { name, active });
  } catch (error) {
    return apiError(error, "Could not update pay component.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Saved." };
}

// --- Employee Compensations ---

export async function saveCompensation(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  const employeeRef = normalize(formData.get("employeeRef"));
  const effectiveFrom = normalize(formData.get("effectiveFrom"));
  const effectiveTo = normalize(formData.get("effectiveTo")) || null;
  const refs = formData.getAll("componentRef").map(normalize);
  const amounts = formData.getAll("componentAmount").map(normalize);
  const prorations = formData.getAll("prorationPolicyCode").map(normalize);
  const strategies = formData.getAll("calculationStrategyCode").map(normalize);

  if (!employeeRef || !effectiveFrom) return { status: "error", message: "Employee and effective date are required." };
  if (refs.length === 0 || refs.some((ref, i) => !ref || !amounts[i])) {
    return { status: "error", message: "Every component line needs a pay component and an amount." };
  }
  const components = refs.map((ref, i) => {
    const [componentCode, componentType] = ref.split("|");
    return {
      componentCode,
      componentType,
      amount: Number(amounts[i]),
      prorationPolicyCode: prorations[i] || null,
      calculationStrategyCode: strategies[i] || null,
    };
  });

  try {
    if (id) {
      const status = normalize(formData.get("status"));
      await apiClient.patch(`/api/v1/payroll/compensations/${id}`, { effectiveFrom, effectiveTo, status, components });
    } else {
      await apiClient.post("/api/v1/payroll/compensations", { employeeRef, effectiveFrom, effectiveTo, components });
    }
  } catch (error) {
    return apiError(error, "Could not save compensation.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: id ? "Compensation updated." : "Compensation created." };
}

// --- Statutory Rules ---

function optionalNumber(value: FormDataEntryValue | null): number | null {
  const text = normalize(value);
  return text ? Number(text) : null;
}

export async function saveStatutoryRule(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  const code = normalize(formData.get("code"));
  const ruleType = normalize(formData.get("ruleType"));
  const effectiveFrom = normalize(formData.get("effectiveFrom"));
  const effectiveTo = normalize(formData.get("effectiveTo")) || null;
  const calculationType = normalize(formData.get("calculationType"));

  if (!effectiveFrom || !calculationType || (!id && (!code || !ruleType))) {
    return { status: "error", message: "Code, rule type, effective date, and calculation type are required." };
  }

  const uppers = formData.getAll("bracketUpper");
  const fixed = formData.getAll("bracketFixed");
  const percentages = formData.getAll("bracketPercentage");
  const brackets = formData.getAll("bracketLower").map((lower, i) => ({
    order: i + 1,
    lowerBound: optionalNumber(lower),
    upperBound: optionalNumber(uppers[i] ?? null),
    fixedAmount: optionalNumber(fixed[i] ?? null),
    percentage: optionalNumber(percentages[i] ?? null),
  }));
  const parameters = {
    amount: optionalNumber(formData.get("amount")),
    percentage: optionalNumber(formData.get("percentage")),
    wageBasisComponentCode: normalize(formData.get("wageBasisComponentCode")) || null,
    minWage: optionalNumber(formData.get("minWage")),
    maxWage: optionalNumber(formData.get("maxWage")),
    cap: optionalNumber(formData.get("cap")),
    brackets: brackets.length > 0 ? brackets : null,
  };

  try {
    if (id) {
      await apiClient.patch(`/api/v1/payroll/statutory-rules/${id}`, { effectiveFrom, effectiveTo, calculationType, parameters });
    } else {
      await apiClient.post("/api/v1/payroll/statutory-rules", {
        code,
        ruleType,
        jurisdiction: normalize(formData.get("jurisdiction")) || null,
        taxRegime: normalize(formData.get("taxRegime")) || null,
        effectiveFrom,
        effectiveTo,
        calculationType,
        parameters,
      });
    }
  } catch (error) {
    return apiError(error, "Could not save statutory rule.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: id ? "Draft rule updated." : `Statutory rule "${code}" created.` };
}

export async function activateStatutoryRule(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/payroll/statutory-rules/${id}/activate`, {});
  } catch (error) {
    return apiError(error, "Could not activate rule.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Rule activated." };
}

export async function deactivateStatutoryRule(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/payroll/statutory-rules/${id}/deactivate`, {});
  } catch (error) {
    return apiError(error, "Could not deactivate rule.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Rule deactivated." };
}

// --- Statutory Profiles ---

export async function upsertStatutoryProfile(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const employeeRef = normalize(formData.get("employeeRef"));
  if (!employeeRef) return { status: "error", message: "Employee ID is required." };

  const body = {
    pfStatus: normalize(formData.get("pfStatus")) || "NOT_APPLICABLE",
    pfUan: normalize(formData.get("pfUan")) || null,
    pfMemberId: normalize(formData.get("pfMemberId")) || null,
    pfEffectiveFrom: normalize(formData.get("pfEffectiveFrom")) || null,
    pfEffectiveTo: normalize(formData.get("pfEffectiveTo")) || null,
    esiStatus: normalize(formData.get("esiStatus")) || "NOT_APPLICABLE",
    esiIdentifier: normalize(formData.get("esiIdentifier")) || null,
    esiEffectiveFrom: normalize(formData.get("esiEffectiveFrom")) || null,
    esiEffectiveTo: normalize(formData.get("esiEffectiveTo")) || null,
    ptStatus: normalize(formData.get("ptStatus")) || "NOT_APPLICABLE",
    ptJurisdiction: normalize(formData.get("ptJurisdiction")) || null,
    ptEffectiveFrom: normalize(formData.get("ptEffectiveFrom")) || null,
    ptEffectiveTo: normalize(formData.get("ptEffectiveTo")) || null,
    taxRegime: normalize(formData.get("taxRegime")) || null,
  };

  try {
    await apiClient.put(`/api/v1/payroll/statutory-profiles/${employeeRef}`, body);
  } catch (error) {
    return apiError(error, "Could not save statutory profile.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Statutory profile saved." };
}

// --- Payroll Exceptions ---

export async function resolveException(_prev: ActionState, formData: FormData): Promise<ActionState> {
  const id = normalize(formData.get("id"));
  try {
    await apiClient.post(`/api/v1/payroll/exceptions/${id}/resolve`, {});
  } catch (error) {
    return apiError(error, "Could not resolve exception.");
  }
  revalidatePath("/payroll/admin");
  return { status: "success", message: "Exception resolved." };
}
