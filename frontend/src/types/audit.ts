export interface AuditEvent {
  id: string;
  schemaVersion: 1 | 2;
  action: string;
  actorUserId?: string | null;
  resourceType: string;
  resourceId: string;
  reportId?: string | null;
  incidentId?: string | null;
  requestId?: string | null;
  occurredAt: string;
  receivedAt: string;
  details: Record<string, string>;
}
export interface Statistics {
  totalEvents: number;
  byAction: { key: string; count: number }[];
}
export interface ReportSummary {
  reportId: string;
  incidentId: string;
  title: string;
  status: string;
  createdAt: string;
}
export interface ReportDetail extends ReportSummary {
  description: string;
  incidentStatus?: string;
}
