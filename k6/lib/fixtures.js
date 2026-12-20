// Dos ciclos de 100 iteraciones por usuario virtual. La operación menos frecuente pesa un 5 %.
export const acceptance = { executor: "per-vu-iterations", vus: 10, iterations: 200,
  maxDuration: "300s", gracefulStop: "15s" };

// Identidades y referencias sintéticas de backend/dev/database/seed.sql.
export const reportId = suffix => "029b0000-0000-7000-8000-000000000" + suffix;
export const incidentId = suffix => "129b0000-0000-7000-8000-000000000" + suffix;
export const routed = reportId("401");
export const corrected = reportId("403");
export const ranking = {
  source: "019a0000-0000-7000-8000-000000000402",
  incident: "119a0000-0000-7000-8000-000000000402",
  candidate: "119a0000-0000-7000-8000-000000000409",
};
