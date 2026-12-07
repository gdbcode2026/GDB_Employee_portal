import { describe, expect, it } from "vitest";
import { formatCurrency } from "@/lib/format";
import { PAYSLIP_COMPANY, componentLabel, orderedLines, payslipDate, payslipGeneratedDate, textOrNotAvailable } from "@/lib/payslip";

describe("payslip presentation rules", () => {
  it("carries the official company details", () => {
    expect(PAYSLIP_COMPANY.name).toBe("Grow Digital Bridge Solutions (OPC) Pvt Ltd");
    expect(PAYSLIP_COMPANY.gstin).toBe("33AANCG3917G1ZM");
    expect(PAYSLIP_COMPANY.addressLines.join(" ")).toContain("Tamil Nadu – 620001");
  });

  it("formats rupees with Indian grouping, as the PDF does", () => {
    expect(formatCurrency(100000, "INR")).toBe("₹1,00,000.00");
    expect(formatCurrency(12345678.5, "INR")).toBe("₹1,23,45,678.50");
    expect(formatCurrency(0, "INR")).toBe("₹0.00");
  });

  it("turns component codes into readable labels", () => {
    expect(componentLabel("BASIC_SALARY")).toBe("Basic Salary");
    expect(componentLabel("OTHER_ALLOWANCE")).toBe("Other Allowance");
    expect(componentLabel("LTA")).toBe("LTA");
    expect(componentLabel("PF")).toBe("Employee PF");
  });

  it("orders familiar components first and keeps the rest as recorded, without adding rows", () => {
    const lines = [{ code: "OTHER_ALLOWANCE", amount: 1 }, { code: "HRA", amount: 2 }, { code: "BONUS", amount: 3 }, { code: "BASIC_SALARY", amount: 4 }];
    expect(orderedLines(lines, "earning").map((line) => line.code)).toEqual(["BASIC_SALARY", "HRA", "OTHER_ALLOWANCE", "BONUS"]);
    expect(orderedLines([], "deduction")).toEqual([]);
  });

  it("shows dates as day/month/year and missing values as Not available", () => {
    expect(payslipDate("2026-04-01")).toBe("01/04/2026");
    expect(payslipDate(null)).toBe("Not available");
    expect(payslipGeneratedDate("2026-04-02T20:00:00Z")).toBe("03/04/2026");
    expect(textOrNotAvailable("  ")).toBe("Not available");
  });
});
