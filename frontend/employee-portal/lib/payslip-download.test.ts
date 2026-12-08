import { afterEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
vi.mock("@/lib/api/client", () => {
  class ApiError extends Error {
    constructor(readonly status: number) {
      super(String(status));
    }
  }
  return { ApiError, apiClient: { get: (path: string) => get(path) } };
});

const { GET } = await import("@/app/payroll/[id]/pdf/route");
const { ApiError } = await import("@/lib/api/client");

const ID = "668ff416-335a-4cb1-8b14-674d4478e431";
const call = (id: string = ID) => GET(new Request("http://localhost/x"), { params: Promise.resolve({ id }) });

function backend(detail: object = { employeeNumber: "SMK-EMP-001", periodMonth: 12, periodYear: 2026 }, downloadUrl: string | null = "http://storage.test/obj?sig=1") {
  get.mockImplementation(async (path: string) => (path.endsWith("/download") ? { downloadUrl } : detail));
}

afterEach(() => {
  get.mockReset();
  vi.unstubAllGlobals();
});

describe("payslip PDF download route", () => {
  it("streams the stored PDF as an attachment with a readable file name and never exposes the storage link", async () => {
    backend();
    const fetched = vi.fn(async () => new Response("%PDF-1.6 dummy", { status: 200 }));
    vi.stubGlobal("fetch", fetched);

    const response = await call();

    expect(response.status).toBe(200);
    expect(response.headers.get("content-type")).toBe("application/pdf");
    expect(response.headers.get("content-disposition")).toBe('attachment; filename="Payslip_SMK-EMP-001_12-2026.pdf"');
    expect(response.headers.get("cache-control")).toContain("no-store");
    expect(await response.text()).toBe("%PDF-1.6 dummy");
    expect(fetched).toHaveBeenCalledWith("http://storage.test/obj?sig=1", { cache: "no-store" });
    expect([...response.headers.values()].join(" ")).not.toContain("storage.test");
  });

  it("names the file without an employee number when none is visible, and strips unsafe characters", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response("x")));
    backend({ employeeNumber: null, periodMonth: 3, periodYear: 2026 });
    expect((await call()).headers.get("content-disposition")).toBe('attachment; filename="Payslip_03-2026.pdf"');
    backend({ employeeNumber: 'E1";\r\n/../x', periodMonth: 3, periodYear: 2026 });
    expect((await call()).headers.get("content-disposition")).toBe('attachment; filename="Payslip_E1-x_03-2026.pdf"');
  });

  it("refuses without touching storage when the backend refuses the caller", async () => {
    const fetched = vi.fn();
    vi.stubGlobal("fetch", fetched);
    for (const [backendStatus, expected] of [[401, 401], [403, 404], [404, 404]]) {
      get.mockRejectedValueOnce(new ApiError(backendStatus));
      expect((await call()).status).toBe(expected);
    }
    expect(fetched).not.toHaveBeenCalled();
  });

  it("rejects an identifier that is not a payslip id before calling any service", async () => {
    expect((await call("../../employees")).status).toBe(404);
    expect(get).not.toHaveBeenCalled();
  });

  it("reports a missing link or an unreadable file as an error, not an empty download", async () => {
    backend(undefined, null);
    expect((await call()).status).toBe(502);
    backend();
    vi.stubGlobal("fetch", vi.fn(async () => new Response("denied", { status: 403 })));
    const response = await call();
    expect(response.status).toBe(502);
    expect(response.headers.get("content-disposition")).toBeNull();
  });
});
