import { Icon } from "@/components/icons";
import { BASE_PATH } from "@/lib/auth/config";

/**
 * A plain link to the server route that streams the stored PDF. Deliberately not a Next.js `Link`:
 * prefetching it would request (and audit) a download nobody asked for.
 */
export function DownloadPayslipButton({ payslipId }: { payslipId: string }) {
  return (
    <a className="btn btn-secondary" href={`${BASE_PATH}/payroll/${payslipId}/pdf`}>
      <Icon name="download" size={16} />
      Download PDF
    </a>
  );
}
