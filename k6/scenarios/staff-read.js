import exec from "k6/execution";
import { sleep } from "k6";
import { actor } from "../lib/auth.js";
import { choice, number, uuid } from "../lib/config.js";
import { duplicateCandidates } from "../lib/checks.js";
import { request } from "../lib/http.js";
import { optionsFor } from "../lib/metrics.js";
import { internalPage, preflight, reviewOutcome } from "../lib/reads.js";

const flow = choice("STAFF_FLOW", "processing", ["processing", "duplicates"]);
const seconds = number("DURATION_SECONDS", 30, 10, 120);
const identity = actor(seconds + 105, true, "OPERATOR");
if (identity.role === "CITIZEN") throw new Error("staff-read exige ACTOR=OPERATOR o ADMIN.");
const expectedCandidate = flow === "duplicates" ? uuid("DUPLICATE_CANDIDATE_ID") : undefined;
export const options = optionsFor(
  { [flow]: { executor: "constant-vus", vus: 1, duration: `${seconds}s`, gracefulStop: "15s" } },
  flow === "processing"
    ? ["reviews", "priority_decisions", "information_responses", "review_outcome"]
    : ["duplicate_candidates"],
  {},
  { smoke: true }
);
const resources = ["reviews", "priority-decisions", "information-responses"];

function candidates(traffic) {
  return request(identity, "GET", "/reports/" + identity.reportId + "/duplicate-candidates",
    "/reports/{reportId}/duplicate-candidates", "duplicate_candidates",
    data => duplicateCandidates(data, identity.incidentId, expectedCandidate), { traffic });
}

export function setup() {
  preflight(identity, true);
  if (flow === "duplicates") {
    if (!candidates("preflight").ok) exec.test.abort("No hay candidato independiente en el ranking.");
    return;
  }
  const [reviews, priority, responses] = resources.map(resource => internalPage(identity, resource, "preflight", 20));
  if (![reviews, priority, responses].every(result => result.ok && result.data.pagination.nextCursor === null)) {
    exec.test.abort("No se pudo leer la tramitación de control.");
  }
  const decisions = reviews.data.data;
  if (decisions.length !== 2 || decisions[0].decision !== "VALIDATE" ||
      decisions[1].decision !== "REQUEST_INFORMATION" ||
      responses.data.data.length !== 1 || responses.data.data[0].reviewId !== decisions[1].id ||
      priority.data.data.length !== 1 || priority.data.data[0].priority !== "HIGH") {
    exec.test.abort("Faltan revisiones, respuesta vinculada o prioridad de control.");
  }
}

export default function () {
  if (flow === "processing") {
    for (const resource of resources) internalPage(identity, resource);
    reviewOutcome(identity);
  } else candidates("nominal");
  sleep(5);
}
