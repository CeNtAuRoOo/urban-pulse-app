import type { Category, Person, Unit } from "./api";

export type ReportStatus = "REPORTED" | "AWAITING_INFORMATION" | "VALIDATED" | "REJECTED";
export type IncidentStatus =
  "PENDING" | "ASSIGNED_TO_DEPARTMENT" | "WORK_ASSIGNED" | "IN_PROGRESS" | "RESOLVED" | "CLOSED";
export type Priority = "LOW" | "MEDIUM" | "HIGH" | "CRITICAL";
export interface Coordinates {
  latitude: number;
  longitude: number;
  accuracyMeters?: number | null;
}
export interface ReportInput {
  title: string;
  description: string;
  coordinates: Coordinates;
  categoryId?: string | null;
}
interface CaseFields {
  incidentId: string;
  title: string;
  category?: Category;
  priority?: Priority;
  location: { coordinates: Coordinates };
  createdAt: string;
  updatedAt: string;
  version: number;
}
export interface ReportSummary extends CaseFields {
  reportId: string;
  status: ReportStatus;
}
export interface Report extends ReportSummary {
  description: string;
  reporter?: Person;
  assignedDepartment?: Unit;
  incidentStatus?: IncidentStatus;
  incidentVersion?: number;
  validatedReportCount?: number;
  associatedAt: string;
  resolvedAt?: string;
  closedAt?: string;
}
export interface Incident extends CaseFields {
  status: IncidentStatus;
  reportCount?: number;
  validatedReportCount: number;
  assignedDepartment?: Unit;
  currentAssignment?: CurrentAssignment;
  resolvedAt?: string;
  closedAt?: string;
}
interface CurrentAssignment {
  id: string;
  incidentId: string;
  teamId?: string;
  departmentMembershipId?: string;
  assignedAt: string;
  acceptedAt?: string;
  accepted: boolean;
}
export type Decision = "VALIDATE" | "REJECT" | "REQUEST_INFORMATION";
export type ReviewRequest = { expectedReportVersion: number } & (
  | { decision: "VALIDATE"; categoryId: string; expectedIncidentVersion: number }
  | { decision: "VALIDATE"; categoryId?: never; expectedIncidentVersion?: never }
  | { decision: "REJECT" | "REQUEST_INFORMATION"; reason: string }
);
interface ReviewResult {
  decision: Decision;
  reviewedAt: string;
  reason: string | null;
  resultingStatus: Exclude<ReportStatus, "REPORTED">;
}
export interface Review extends ReviewResult {
  id: string;
  reportId: string;
  reviewedBy: Person;
}
export interface ReviewOutcome {
  reportId: string;
  status: ReportStatus;
  informationPending: boolean;
  latestReview: (ReviewResult & { responsible: "Ayuntamiento" }) | null;
}
export interface InformationResponse {
  id: string;
  reportId: string;
  reviewId: string;
  message: string;
  respondedBy: Person | null;
  respondedAt: string;
}
export interface Candidate {
  candidateIncidentId: string;
  score: number;
  distanceMeters: number;
  differenceHours: number;
  nonRejectedCount: number;
  reasons: ("NEARBY_LOCATION" | "CLOSE_IN_TIME" | "SAME_CATEGORY" | "REPORT_SUPPORT")[];
}
export interface ReassociationRequest {
  sourceIncidentId: string;
  incidentId: string;
  expectedReportVersion: number;
  expectedSourceIncidentVersion: number;
  expectedTargetIncidentVersion: number;
  categoryId?: string;
}
export interface PriorityDecision {
  id: string;
  incidentId: string;
  departmentId: string | null;
  priority: Priority;
  source: "MANUAL" | "ASSISTED";
  justification: string;
  decidedBy: Person;
  decidedAt: string;
}
export interface Referral {
  id: string;
  incidentId: string;
  fromDepartment: Unit | null;
  toDepartment: Unit;
  referredBy: Person;
  reason: string;
  referredAt: string;
  previousCategoryId: string | null;
  categoryId: string;
}
export type AssignmentRequest = {
  expectedIncidentVersion: number;
  reason: string;
  expectedAssignmentId?: string;
} & ({ teamId: string; technicianId?: never } | { technicianId: string; teamId?: never });
export interface Assignment {
  id: string;
  incidentId: string;
  departmentId: string;
  teamId: string | null;
  departmentMembershipId: string | null;
  assignedAt: string;
  assignedBy: string;
  reason: string;
  acceptedAt: string | null;
  acceptedBy: string | null;
  endedAt: string | null;
  endedBy: string | null;
  outcome: "RESOLVED" | "REASSIGNED" | "WITHDRAWN" | null;
  endReason: string | null;
}
export type ChangeRequest = { expectedIncidentVersion: number } & (
  | { toStatus: "IN_PROGRESS"; assignmentId: string }
  | { toStatus: "RESOLVED"; assignmentId: string; resolutionNotes: string }
  | { toStatus: "CLOSED" | "ASSIGNED_TO_DEPARTMENT"; reason: string }
);
export interface StatusChange {
  id: string;
  incidentId: string;
  assignmentId: string | null;
  changedByUserId: string;
  fromStatus: IncidentStatus;
  toStatus: IncidentStatus;
  changedAt: string;
  reason: string | null;
  resolutionNotes: string | null;
}
export interface Notice {
  id: string;
  body: string;
  createdAt: string;
}
export interface Comment extends Notice {
  incidentId: string;
  authorId: string;
  visibility: "PUBLIC" | "INTERNAL";
}
interface ImageData {
  id: string;
  contentType: "image/jpeg" | "image/png";
  sizeBytes: number;
  createdAt: string;
  description: string | null;
}
interface Attachment extends ImageData {
  reportId: string;
  originalFilename: string;
  uploadedBy: string | null;
}
interface WorkEvidence extends ImageData {
  assignmentId: string;
  fileName: string;
  uploadedBy: string;
}
export type Evidence = Attachment | WorkEvidence;
export interface Asset {
  id: number;
  sourceTable: string;
  name: string | null;
  category: string | null;
  description: string | null;
  address: null;
  phone: null;
  email: null;
  url: null;
  geom: string;
}
export interface MapPoint {
  type: "INCIDENT";
  incidentId: string;
  title: string;
  category?: Pick<Category, "id" | "name">;
  status: IncidentStatus;
  priority?: Priority;
  createdAt: string;
  coordinates: Coordinates;
  coordinatePrecision: "EXACT" | "APPROXIMATE";
  canAccessPrivateDetail: boolean;
}
interface MapCluster {
  type: "CLUSTER";
  clusterId: string;
  coordinates: Coordinates;
  incidentCount: number;
}
export type MapFeature = MapPoint | MapCluster;
export interface MapResult {
  items: MapFeature[];
  count: number;
  totalIncidents: number;
}
