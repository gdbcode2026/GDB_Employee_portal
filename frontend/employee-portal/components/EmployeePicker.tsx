"use client";

import { createContext, useContext, type ReactNode } from "react";
import type { EmployeeOption } from "@/lib/employees";

const EmployeeOptionsContext = createContext<EmployeeOption[] | null>(null);

export function EmployeeOptionsProvider({ options, children }: { options: EmployeeOption[] | null; children: ReactNode }) {
  return <EmployeeOptionsContext.Provider value={options}>{children}</EmployeeOptionsContext.Provider>;
}

interface EmployeeSelectProps {
  name: string;
  id?: string;
  defaultValue?: string;
  required?: boolean;
  multiple?: boolean;
  placeholder?: string;
  options?: EmployeeOption[];
  "aria-label"?: string;
}

export function EmployeeSelect({ options, defaultValue = "", multiple, placeholder = "Select an employee", ...props }: EmployeeSelectProps) {
  const loaded = useContext(EmployeeOptionsContext);
  const list = options ?? loaded;

  if (!list) {
    return <input {...props} type="text" defaultValue={defaultValue} placeholder={multiple ? "Employee IDs, comma separated" : "Employee ID"} />;
  }

  // A saved value outside the list must stay selected, or saving the form would silently change it.
  const missing = defaultValue && !list.some((option) => option.id === defaultValue);

  return (
    <select {...props} multiple={multiple} defaultValue={multiple ? [] : defaultValue}>
      {!multiple && <option value="">{placeholder}</option>}
      {missing && <option value={defaultValue}>{defaultValue}</option>}
      {list.map((option) => (
        <option key={option.id} value={option.id}>
          {option.label}
        </option>
      ))}
    </select>
  );
}
