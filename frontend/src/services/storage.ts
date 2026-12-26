import { decodeCredential, sessionKey, type Credential } from "./credentials";

export async function readSession() {
  try {
    const value = decodeCredential(sessionStorage.getItem(sessionKey));
    await saveSession(value);
    return value;
  } catch {
    return null;
  }
}
export async function saveSession(value: Credential | null) {
  try {
    if (value) sessionStorage.setItem(sessionKey, JSON.stringify(value));
    else sessionStorage.removeItem(sessionKey);
  } catch {
    /* El navegador puede impedir el almacenamiento. La sesión continúa en memoria. */
  }
}
