import type { Identity, Membership } from "../types/api";
import type { Report } from "../types/operations";

export function permissions(user?: Identity, report?: Report) {
  const authenticated = !!user?.active && user.emailVerified && user.roles.includes("CITIZEN");
  const admin = authenticated && !!user?.roles.includes("ADMIN");
  const staff = authenticated && (admin || !!user?.roles.includes("OPERATOR"));
  const owner = authenticated && report?.reporter?.id === user?.id;
  const active = (m: Membership) => authenticated && !m.leftAt && m.department.active;
  const memberships = (user?.memberships ?? []).filter(active);
  const coordination = memberships.filter((m) => m.role === "DEPARTMENT_COORDINATOR");
  const technical = memberships.filter((m) => m.role === "TECHNICIAN");
  const editable = owner || staff;
  return {
    authenticated,
    admin,
    staff,
    dashboard: staff || coordination.length > 0 || technical.length > 0,
    owner,
    coordination,
    technical,
    coordinates: (id?: string) => coordination.some((m) => m.department.id === id),
    technician: (id?: string) => technical.some((m) => m.department.id === id),
    audit: authenticated && (admin || !!user?.roles.includes("AUDITOR")),
    edit: editable && report?.status === "REPORTED",
    attachments: editable && (report?.status === "REPORTED" || report?.status === "AWAITING_INFORMATION"),
    review:
      staff &&
      !!report?.reporter &&
      !owner &&
      (report.status === "REPORTED" || report.status === "AWAITING_INFORMATION"),
    respond: owner && report?.status === "AWAITING_INFORMATION",
  };
}
