import { apiClient } from "@/lib/api/client";
import type { EmployeeResponse, EmployeeSummary, PageResponse } from "@/lib/api/types";

export interface EmployeeOption {
  id: string;
  label: string;
}

function toOption(employee: EmployeeSummary | EmployeeResponse): EmployeeOption {
  const inactive = employee.status === "INACTIVE" ? ", inactive" : "";
  return { id: employee.id, label: `${employee.firstName} ${employee.lastName} (${employee.employeeNumber}${inactive})` };
}

/** The employees the caller may see, plus the caller. Null when listing is not allowed, so forms fall back to an ID box. */
export async function loadEmployeeOptions(): Promise<EmployeeOption[] | null> {
  const employees: EmployeeSummary[] = [];
  try {
    for (let page = 0; page < 10; page += 1) {
      const result = await apiClient.get<PageResponse<EmployeeSummary>>(
        `/api/v1/employees?page=${page}&size=200&sort=firstName`,
      );
      employees.push(...result.items);
      if (result.items.length === 0 || employees.length >= result.page.total) break;
    }
  } catch {
    return null;
  }
  const options = employees.map(toOption);
  try {
    const self = await apiClient.get<EmployeeResponse>("/api/v1/employees/me");
    if (!options.some((option) => option.id === self.id)) options.push(toOption(self));
  } catch {
    // Accounts without an employee profile still get the list.
  }
  return options;
}

export function employeeName(options: EmployeeOption[] | null, id: string): string {
  return options?.find((option) => option.id === id)?.label ?? id;
}
