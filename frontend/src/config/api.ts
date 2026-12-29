/** Solo se incrustan los orígenes públicos. Nunca se aceptan credenciales ni rutas arbitrarias. */
export function apiUrl(value: string | undefined, variable: string) {
  const invalid = () => new Error(`Revisa el origen público ${variable} de Expo.`);
  if (!value) throw invalid();
  let url: URL;
  try {
    url = new URL(value.trim());
  } catch {
    throw invalid();
  }
  if (
    !["https:", "http:"].includes(url.protocol) ||
    url.username ||
    url.password ||
    url.search ||
    url.hash ||
    !["/", "/api/v1", "/api/v1/"].includes(url.pathname)
  )
    throw invalid();
  return url.origin + "/api/v1";
}
export const API_URL = apiUrl(process.env.EXPO_PUBLIC_API_URL, "EXPO_PUBLIC_API_URL");
export const AUDIT_API_URL = apiUrl(process.env.EXPO_PUBLIC_AUDIT_API_URL, "EXPO_PUBLIC_AUDIT_API_URL");
export const CONTEXT_API_URL = apiUrl(process.env.EXPO_PUBLIC_CONTEXT_API_URL, "EXPO_PUBLIC_CONTEXT_API_URL");
