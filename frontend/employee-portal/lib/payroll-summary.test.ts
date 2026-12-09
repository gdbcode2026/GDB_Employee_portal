import { describe, expect, it } from "vitest";
import type { PayrollRunCostSummary } from "@/lib/api/types";
import { summarizeRuns } from "./payroll-summary";

function run(runType: "REGULAR" | "ADJUSTMENT", net: number): PayrollRunCostSummary {
  return {
    runId: `${runType}-${net}`,
    runType,
    totalGrossPay: net + 100,
    totalDeductions: 100,
    totalEmployerContributions: 10,
    totalNetPay: net,
  } as PayrollRunCostSummary;
}

describe("summarizeRuns", () => {
  it("does not add an adjustment run to the regular total for the same period", () => {
    const { regular, adjustment } = summarizeRuns([run("REGULAR", 65300), run("REGULAR", 157750), run("ADJUSTMENT", 158550)]);
    expect(regular.netPay).toBe(223050);
    expect(regular.runs).toBe(2);
    expect(adjustment.netPay).toBe(158550);
    expect(adjustment.runs).toBe(1);
  });

  it("returns zeros when there are no runs of a type", () => {
    const { regular, adjustment } = summarizeRuns([run("REGULAR", 100)]);
    expect(regular.netPay).toBe(100);
    expect(adjustment).toEqual({ runs: 0, grossPay: 0, deductions: 0, employerContributions: 0, netPay: 0 });
  });
});
