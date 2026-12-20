function apiUrl(value: string | undefined, variable: string): string {
  const origin = value?.trim().replace(/\/+$/, "");
  if (!origin || origin === "#####") throw new Error(`Falta ${variable} en la configuración de Expo.`);
  return origin.endsWith("/api/v1") ? origin : `${origin}/api/v1`;
}

export const API_URL = apiUrl(process.env.EXPO_PUBLIC_API_URL, "EXPO_PUBLIC_API_URL");
export const AUDIT_API_URL = apiUrl(process.env.EXPO_PUBLIC_AUDIT_API_URL, "EXPO_PUBLIC_AUDIT_API_URL");
