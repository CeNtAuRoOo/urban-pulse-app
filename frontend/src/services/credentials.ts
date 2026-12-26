export type Credential = { accessToken: string; expiresAt: number };
export const sessionKey = "urbanpulse.session.v1";
export function validCredential(value: Credential): boolean {
  return (
    typeof value.accessToken === "string" &&
    /^[A-Za-z0-9._~-]+$/.test(value.accessToken) &&
    Number.isFinite(value.expiresAt) &&
    value.expiresAt > Date.now()
  );
}
export function decodeCredential(raw: string | null): Credential | null {
  if (!raw) return null;
  try {
    const { accessToken, expiresAt } = JSON.parse(raw);
    if (validCredential({ accessToken, expiresAt })) return { accessToken, expiresAt };
  } catch {
    /* El almacenamiento puede contener una versión anterior o incompleta. */
  }
  return null;
}
