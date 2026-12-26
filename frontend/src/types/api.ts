/** Contrato público municipal 0.10.0. Las propiedades opcionales se omiten según el ámbito. */
type GlobalRole = "CITIZEN" | "OPERATOR" | "ADMIN" | "AUDITOR";
type DepartmentRole = "DEPARTMENT_COORDINATOR" | "TECHNICIAN";
export type StaffRole = Exclude<GlobalRole, "CITIZEN"> | DepartmentRole;
export type Role = GlobalRole | DepartmentRole;
export interface Page<T> {
  data: T[];
  pagination: { page: number; pageSize: number; totalItems: number; totalPages: number };
}
export interface CursorPage<T> {
  data: T[];
  pagination: { pageSize: number; nextCursor: string | null };
}

export interface Person {
  id: string;
  displayName: string;
}
interface SessionUser extends Person {
  emailVerified: boolean;
  roles: GlobalRole[];
}
export interface Account extends SessionUser {
  active: boolean;
}
export interface User extends Account {
  email: string;
  createdAt: string;
}
export interface TokenDTO {
  accessToken: string;
  tokenType: "Bearer";
  expiresIn: number;
  user: SessionUser;
}
export interface Category {
  id: string;
  name: string;
  description: string | null;
  active: boolean;
}
export interface Department extends Category {
  code: string;
}
export type Unit = Pick<Department, "id" | "name" | "code">;
export interface Membership {
  id: string;
  department: Department;
  role: DepartmentRole;
  joinedAt: string;
  leftAt: string | null;
}
export interface Identity extends User {
  memberships: Membership[];
}

export type InvitationStatus = "ACTIVE" | "REDEEMED" | "REVOKED" | "EXPIRED";
export type InvitationRequest = { email: string } & (
  | { role: DepartmentRole; departmentId: string }
  | { role: Exclude<StaffRole, DepartmentRole>; departmentId?: never }
);
export interface Invitation {
  id: string;
  email: string;
  role: StaffRole;
  status: InvitationStatus;
  departmentId?: string;
  createdBy: string;
  createdAt: string;
  expiresAt: string;
  redeemedBy?: string;
  redeemedAt?: string;
  revokedBy?: string;
  revokedAt?: string;
}
export interface Redemption {
  invitationId: string;
  role: StaffRole;
  scope: "GLOBAL" | "DEPARTMENT";
  departmentId?: string;
  redeemedAt: string;
}
export interface Team extends Unit {
  departmentId: string;
  description?: string | null;
  active: boolean;
  createdAt: string;
  updatedAt: string;
  version: number;
  eligible: boolean;
}
export interface Technician extends Person {
  departmentId: string;
  userId: string;
  roleCode: string;
  joinedAt: string;
  leftAt?: string | null;
  active: boolean;
  eligible: boolean;
}
export interface TeamMember extends Technician {
  teamId: string;
  departmentMembershipId: string;
}
