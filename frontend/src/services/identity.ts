import { ApiError, type Api } from "./http";
import type { User, CursorPage, Membership, Identity } from "../types/api";

/** La sesión no contiene permisos departamentales. Leerlos completos antes de abrir el área privada. */
export async function loadIdentity(api: Api, signal?: AbortSignal): Promise<Identity | null> {
  let user: User;
  try {
    user = (await api<User>("/users/me", { signal })).data;
  } catch (error) {
    if (error instanceof ApiError && error.status === 403 && error.code === "EMAIL_NOT_VERIFIED") return null;
    throw error;
  }
  if (!user.active || !user.roles.includes("CITIZEN")) throw new ApiError(401, "ACCOUNT_INACTIVE");
  if (!user.emailVerified) return null;
  let cursor: string | undefined;
  const seen = new Set<string>();
  const memberships = new Map<string, Membership>();
  do {
    const response = await api<CursorPage<Membership>>("/users/me/department-memberships", {
      query: { active: true, pageSize: 100, cursor },
      signal,
    });
    for (const entry of response.data.data) memberships.set(entry.id, entry);
    cursor = response.data.pagination.nextCursor ?? undefined;
    if (cursor && seen.has(cursor)) throw new ApiError(500, "INVALID_RESPONSE");
    if (cursor) seen.add(cursor);
  } while (cursor);
  return { ...user, memberships: [...memberships.values()] };
}
export function scopeKey(actor: Identity | null) {
  return actor
    ? JSON.stringify([
        actor.id,
        [...actor.roles].sort(),
        actor.memberships.map((m) => [m.id, m.role, m.department.id, m.department.active]),
      ])
    : "";
}
