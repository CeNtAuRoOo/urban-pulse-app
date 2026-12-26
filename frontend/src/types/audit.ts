import type { Person } from "./api";
import type { Decision, Priority } from "./operations";

/** Proyecciones públicas del servicio de auditoría 1.0.0. */
export interface AuditEvent {
  id: string;
  schemaVersion: 1 | 2;
  source: "urbanpulse-backend";
  action: string;
  resourceType: string;
  resourceId: string;
  actorUserId?: string | null;
  reportId?: string | null;
  incidentId?: string | null;
  occurredAt: string;
  receivedAt: string;
  requestId?: string | null;
  summary?: string | null;
  details: Record<string, string>;
}
interface Count {
  key: string;
  count: number;
}
export interface Statistics {
  fromDate: string;
  toDate: string;
  totalEvents: number;
  byAction: Count[];
  byResourceType: Count[];
  byDay: Count[];
}
export interface HistoryEvent {
  id: string;
  eventType:
    | "CREATED"
    | "UPDATED"
    | "REVIEWED"
    | "INFORMATION_RESPONDED"
    | "DEPARTMENT_REFERRED"
    | "DEPARTMENT_TRANSFERRED"
    | "WORK_ASSIGNED"
    | "IN_PROGRESS"
    | "ASSIGNED_TO_DEPARTMENT"
    | "RESOLVED"
    | "REOPENED"
    | "CLOSED"
    | "PRIORITY_CHANGED";
  occurredAt: string;
  actor?: Person;
  summary: string;
  details: {
    departmentId?: string;
    departmentName?: string;
    version?: string;
    decision?: Decision;
    reason?: string;
    priority?: Priority;
  };
}
