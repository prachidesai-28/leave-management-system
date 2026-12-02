/** Human names for role codes. The three tiers are Employee, Department HR and Super Admin. */
const LABELS: Record<string, string> = {
  PLATFORM_ADMIN: "Super Admin",
  HR_ADMIN: "Department HR",
  EMPLOYEE: "Employee",
  MANAGER: "Manager (retired)",
};

export function roleLabel(code: string): string {
  return LABELS[code] ?? code.replaceAll("_", " ").toLowerCase();
}

/** The highest tier the user holds, for display. */
export function primaryRole(roles: string[] | undefined): string {
  if (!roles?.length) return "";
  for (const r of ["PLATFORM_ADMIN", "HR_ADMIN", "EMPLOYEE"]) if (roles.includes(r)) return roleLabel(r);
  return roleLabel(roles[0]!);
}
