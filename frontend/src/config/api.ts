const configuredUrl = (process.env.EXPO_PUBLIC_API_URL || "http://localhost:8080").replace(/\/+$/, "");
export const API_URL = configuredUrl.endsWith("/api/v1") ? configuredUrl : `${configuredUrl}/api/v1`;

const auditUrl = (process.env.EXPO_PUBLIC_AUDIT_API_URL || "http://localhost:8081").replace(/\/+$/, "");
export const AUDIT_API_URL = auditUrl.endsWith("/api/v1") ? auditUrl : `${auditUrl}/api/v1`;
