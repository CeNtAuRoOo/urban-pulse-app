import * as SecureStore from "expo-secure-store";
import { decodeCredential, sessionKey, type Credential } from "./credentials";

let writes = Promise.resolve();
export async function readSession() {
  try {
    const value = decodeCredential(await SecureStore.getItemAsync(sessionKey));
    await saveSession(value);
    return value;
  } catch {
    return null;
  }
}
export function saveSession(value: Credential | null) {
  writes = writes
    .then(async () => {
      if (value)
        await SecureStore.setItemAsync(sessionKey, JSON.stringify(value), {
          keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
        });
      else await SecureStore.deleteItemAsync(sessionKey);
    })
    .catch(() => {
      /* La sesión continúa en memoria si no está disponible el almacén seguro. */
    });
  return writes;
}
