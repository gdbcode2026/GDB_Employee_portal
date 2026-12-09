import type { PayrollRunCostSummary } from "@/lib/api/types";

export interface RunTotals {
  runs: number;
  grossPay: number;
  deductions: number;
  employerContributions: number;
  netPay: number;
}

const EMPTY: RunTotals = { runs: 0, grossPay: 0, deductions: 0, employerContributions: 0, netPay: 0 };

function sum(runs: PayrollRunCostSummary[]): RunTotals {
  return runs.reduce(
    (acc, run) => ({
      runs: acc.runs + 1,
      grossPay: acc.grossPay + run.totalGrossPay,
      deductions: acc.deductions + run.totalDeductions,
      employerContributions: acc.employerContributions + run.totalEmployerContributions,
      netPay: acc.netPay + run.totalNetPay,
    }),
    EMPTY,
  );
}

/**
 * Headline totals for the Payroll Cost Summary. An ADJUSTMENT run re-calculates the same period in
 * full, so adding it to the REGULAR run would count that period twice. The two run types are
 * therefore totalled separately and never combined (GDB decision, REPORTING_V1_REQUIREMENTS D3).
 */
export function summarizeRuns(runs: PayrollRunCostSummary[]): { regular: RunTotals; adjustment: RunTotals } {
  return {
    regular: sum(runs.filter((run) => run.runType !== "ADJUSTMENT")),
    adjustment: sum(runs.filter((run) => run.runType === "ADJUSTMENT")),
  };
}
