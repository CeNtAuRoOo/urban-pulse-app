import { type Tone, tone } from "@/design/tokens";
import type { IncidentStatus, Priority, ReportStatus } from "@/types/operations";
import { reportLabels, statusLabels, priorities } from "@/services/format";
import { Badge, Copy, Icon, Row, type IconName } from "./ui";

type Label = [Tone, IconName];
const reports: Record<ReportStatus, Label> = {
  REPORTED: ["info", "clock-3"],
  AWAITING_INFORMATION: ["warning", "message-circle-question-mark"],
  VALIDATED: ["success", "check"],
  REJECTED: ["danger", "x"],
};
const incidents: Record<IncidentStatus, Label> = {
  PENDING: ["neutral", "clock-3"],
  ASSIGNED_TO_DEPARTMENT: ["info", "building-2"],
  WORK_ASSIGNED: ["special", "hard-hat"],
  IN_PROGRESS: ["warning", "wrench"],
  RESOLVED: ["success", "circle-check"],
  CLOSED: ["neutral", "archive"],
};
const priorityTones: Record<Priority, Tone> = {
  LOW: "neutral",
  MEDIUM: "info",
  HIGH: "warning",
  CRITICAL: "danger",
};
export function ReportBadge({ status }: { status: ReportStatus }) {
  const [kind, icon] = reports[status];
  return (
    <Badge kind={kind} icon={icon}>
      {reportLabels[status]}
    </Badge>
  );
}
export function IncidentBadge({ status }: { status: IncidentStatus }) {
  const [kind, icon] = incidents[status];
  return (
    <Badge kind={kind} icon={icon}>
      {statusLabels[status]}
    </Badge>
  );
}
export function PriorityMark({ priority }: { priority?: Priority }) {
  const color = tone[priority ? priorityTones[priority] : "neutral"][0];
  return (
    <Row style={{ gap: 5, flexWrap: "nowrap" }}>
      <Icon name="flag" size={15} color={color} />
      <Copy variant="label" color={color}>
        {priority ? priorities[priority] : "Sin prioridad"}
      </Copy>
    </Row>
  );
}
export function ActiveBadge({ active }: { active: boolean }) {
  return (
    <Badge kind={active ? "success" : "neutral"} icon={active ? "circle-check" : "circle-minus"}>
      {active ? "Activo" : "Inactivo"}
    </Badge>
  );
}
