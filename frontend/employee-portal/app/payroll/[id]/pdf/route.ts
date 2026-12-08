import { apiClient, ApiError } from "@/lib/api/client";
import type { PayslipDetail, PayslipDownloadResponse } from "@/lib/api/types";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function problem(status: number, message: string): Response {
  return new Response(message, { status, headers: { "content-type": "text/plain; charset=utf-8", "cache-control": "private, no-store" } });
}

/** `Payslip_<employee number>_<MM-YYYY>.pdf`, reduced to characters that are safe in a file name. */
function fileName(detail: PayslipDetail): string {
  const number = detail.employeeNumber?.replace(/[^A-Za-z0-9-]+/g, "-");
  const period = `${String(detail.periodMonth).padStart(2, "0")}-${detail.periodYear}`;
  return `Payslip_${number ? `${number}_` : ""}${period}.pdf`;
}

/**
 * Sends the stored payslip PDF to the signed-in user. Payroll Service decides, on every request, whether
 * this caller may have it; only then does it return Document Service's short-lived storage link. The link
 * is followed here on the server, so it never reaches the browser.
 */
export async function GET(_request: Request, { params }: { params: Promise<{ id: string }> }): Promise<Response> {
  const { id } = await params;
  if (!UUID.test(id)) return problem(404, "This payslip was not found.");

  try {
    const reference = await apiClient.get<PayslipDownloadResponse>(`/api/v1/payroll/payslips/${id}/download`);
    if (!reference.downloadUrl) return problem(502, "The payslip file is not available for download right now.");

    const detail = await apiClient.get<PayslipDetail>(`/api/v1/payroll/payslips/${id}`);
    const stored = await fetch(reference.downloadUrl, { cache: "no-store" });
    if (!stored.ok || !stored.body) return problem(502, "The payslip file could not be read from storage. Please try again.");

    return new Response(stored.body, {
      status: 200,
      headers: {
        "content-type": "application/pdf",
        "content-disposition": `attachment; filename="${fileName(detail)}"`,
        "cache-control": "private, no-store",
        "x-content-type-options": "nosniff",
      },
    });
  } catch (error) {
    if (error instanceof ApiError) {
      if (error.status === 401) return problem(401, "Your session has ended. Sign in again to download the payslip.");
      if (error.status === 403 || error.status === 404) return problem(404, "This payslip was not found or is not visible to you.");
    }
    return problem(502, "The payslip could not be downloaded. Please try again.");
  }
}
