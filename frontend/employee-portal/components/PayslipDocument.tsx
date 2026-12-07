import localFont from "next/font/local";
import type { PayslipDetail } from "@/lib/api/types";
import { formatCurrency, formatPeriodLabel } from "@/lib/format";
import {
  PAYSLIP_COMPANY,
  componentLabel,
  orderedLines,
  payslipDate,
  payslipGeneratedDate,
  textOrNotAvailable,
} from "@/lib/payslip";
import { PrintButton } from "@/components/PrintButton";
import logo from "./payslip-assets/gdb-logo.png";

// The same Noto Sans weights the PDF embeds, served from this application (no third-party request).
const notoSans = localFont({
  src: [
    { path: "./payslip-assets/NotoSans-Regular.ttf", weight: "400", style: "normal" },
    { path: "./payslip-assets/NotoSans-Medium.ttf", weight: "500", style: "normal" },
    { path: "./payslip-assets/NotoSans-Bold.ttf", weight: "700", style: "normal" },
  ],
  display: "swap",
});

const money = (amount: number) => formatCurrency(amount, "INR");

export function PayslipDocument({ payslip, actions }: { payslip: PayslipDetail; actions?: React.ReactNode }) {
  const period = formatPeriodLabel(payslip.periodYear, payslip.periodMonth);
  const earnings = orderedLines(payslip.earnings, "earning");
  const deductions = orderedLines(payslip.deductions, "deduction");
  const rows = Array.from({ length: Math.max(earnings.length, deductions.length) }, (_, index) => ({
    earning: earnings[index],
    deduction: deductions[index],
  }));

  const summary: [string, string][] = [
    ["Employee Name", textOrNotAvailable(payslip.employeeName)],
    ["Designation", textOrNotAvailable(payslip.designation)],
    ["Employee ID", textOrNotAvailable(payslip.employeeNumber)],
    ...(payslip.department?.trim() ? ([["Department", payslip.department]] as [string, string][]) : []),
    ["Date of Joining", payslipDate(payslip.joiningDate)],
    ["Pay Period", period],
    ["Pay Date", payslipDate(payslip.paymentDate)],
  ];

  return (
    <div>
      <div className="payslip-actions">
        <PrintButton />
        {actions}
      </div>

      <div className={`payslip-sheet ${notoSans.className}`}>
        <header className="payslip-header">
          <img className="payslip-logo" src={logo.src} width={logo.width} height={logo.height} alt="Grow Digital Bridge" />
          <div className="payslip-company">
            <div className="payslip-company-name">{PAYSLIP_COMPANY.name}</div>
            {PAYSLIP_COMPANY.addressLines.map((line) => (
              <div key={line}>{line}</div>
            ))}
            <div>GSTIN: {PAYSLIP_COMPANY.gstin}</div>
          </div>
          <div className="payslip-period">
            <span>Payslip For the Month</span>
            <strong>{period}</strong>
          </div>
        </header>

        <div className="payslip-summary">
          <section>
            <h3>Employee Summary</h3>
            <dl className="payslip-fields">
              {summary.map(([label, value]) => (
                <div key={label}>
                  <dt>{label}</dt>
                  <dd>{value}</dd>
                </div>
              ))}
            </dl>
          </section>
          <aside className="payslip-netcard">
            <div className="payslip-netcard-amount">
              <strong>{money(payslip.netPay)}</strong>
              <span>Employee Net Pay</span>
            </div>
          </aside>
        </div>

        <div className="payslip-table-frame">
          <table className="payslip-table">
            <thead>
              <tr>
                <th scope="col">Earnings</th>
                <th scope="col">Amount</th>
                <th scope="col">Deductions</th>
                <th scope="col">Amount</th>
              </tr>
            </thead>
            <tbody>
              {rows.map(({ earning, deduction }, index) => (
                <tr key={index}>
                  <td>{earning && componentLabel(earning.code)}</td>
                  <td>{earning && money(earning.amount)}</td>
                  <td>{deduction && componentLabel(deduction.code)}</td>
                  <td>{deduction && money(deduction.amount)}</td>
                </tr>
              ))}
            </tbody>
            <tbody className="payslip-table-total">
              <tr>
                <td>Gross Earnings</td>
                <td>{money(payslip.grossPay)}</td>
                <td>Total Deductions</td>
                <td>{money(payslip.totalDeductions)}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <div className="payslip-keep">
          <div className="payslip-net">
            <div>
              <strong>TOTAL NET PAYABLE</strong>
              <span>Gross Earnings - Total Deductions</span>
            </div>
            <div className="payslip-net-amount">{money(payslip.netPay)}</div>
          </div>
          <p className="payslip-words">
            Amount In Words : <strong>{payslip.amountInWords}</strong>
          </p>
        </div>

        <footer className="payslip-footer">
          <p>{PAYSLIP_COMPANY.footerDeclaration}</p>
          <small>Private and Confidential | Generated: {payslipGeneratedDate(payslip.generatedAt)}</small>
        </footer>
      </div>
    </div>
  );
}
