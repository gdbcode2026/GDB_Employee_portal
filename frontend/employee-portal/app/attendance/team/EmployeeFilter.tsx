"use client";

import { useRouter, useSearchParams } from "next/navigation";

interface Employee {
  id: string;
  name: string;
}

export function EmployeeFilter({ employees }: { employees: Employee[] }) {
  const router = useRouter();
  const searchParams = useSearchParams();
  const current = searchParams.get("employeeId") ?? "";

  function handleChange(event: React.ChangeEvent<HTMLSelectElement>) {
    const value = event.target.value;
    const params = new URLSearchParams(searchParams.toString());
    if (value) {
      params.set("employeeId", value);
    } else {
      params.delete("employeeId");
    }
    params.delete("page");
    router.push(`/attendance/team?${params.toString()}`);
  }

  return (
    <div className="filter-bar">
      <label htmlFor="employee-filter">Filter by employee</label>
      <select id="employee-filter" value={current} onChange={handleChange}>
        <option value="">All employees</option>
        {employees.map((e) => (
          <option key={e.id} value={e.id}>
            {e.name}
          </option>
        ))}
      </select>
    </div>
  );
}
