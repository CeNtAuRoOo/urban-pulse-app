import exec from "k6/execution";
import { group, sleep } from "k6";
import { actor } from "../lib/auth.js";
import { isUuid, number, requireFlag, uuid } from "../lib/config.js";
import { category, historyItem, reportDetail, cursorPage, strongEtag } from "../lib/checks.js";
import { header, request } from "../lib/http.js";
import { optionsFor } from "../lib/metrics.js";
import { preflight } from "../lib/reads.js";

requireFlag("K6_ENABLE_WRITES");
const identity = actor(300);
if (identity.role !== "CITIZEN")
  throw new Error("El smoke de escritura exige ACTOR=CITIZEN sin roles de personal.");
const runId = __ENV.RUN_ID;
if (!runId || !/^[a-zA-Z0-9-]{8,64}$/.test(runId))
  throw new Error("RUN_ID: identificador único de ejecución de 8..64 caracteres ASCII alfanuméricos/guion.");
const categoryId = uuid("CATEGORY_ID", false);
const latitude = number("WRITE_LATITUDE", 36.7213, -90, 90, false);
const longitude = number("WRITE_LONGITUDE", -4.4214, -180, 180, false);
export const options = optionsFor(
  { write_smoke: { executor: "shared-iterations", vus: 1, iterations: 1, maxDuration: "3m" } },
  ["create", "detail", "patch", "history"],
  {},
  { smoke: true }
);
export function setup() {
  preflight(identity);
  if (
    categoryId &&
    !request(
      identity,
      "GET",
      `/categories/${categoryId}`,
      "/categories/{categoryId}",
      "category_fixture",
      (data) => category(data) && data.id === categoryId && data.active === true,
      { traffic: "preflight" }
    ).ok
  ) {
    exec.test.abort("CATEGORY_ID no corresponde a una categoría activa.");
  }
}

function required(result, message) {
  if (!result.ok) exec.test.abort(message);
  return result;
}

export default function () {
  // También limita POST ante un override accidental de VUs/iteraciones en la CLI local.
  if (__VU !== 1 || __ITER !== 0)
    exec.test.abort("Smoke acotado a un VU y una iteración. No ampliar con opciones CLI.");
  group("alta, corrección e historial propios", () => {
    const title = `Prueba k6 ${runId}-${__VU}-${__ITER}`;
    const created = required(
      request(
        identity,
        "POST",
        "/reports",
        "/reports",
        "create",
        (data) =>
          isUuid(data.reportId) &&
          reportDetail(data, data.reportId, identity.subject) &&
          data.title === title &&
          data.status === "REPORTED",
        {
          status: 201,
          body: {
            title,
            description: "Aviso sintético para comprobar el recorrido controlado de k6.",
            coordinates: { latitude, longitude },
            ...(categoryId ? { categoryId } : {}),
          },
          extraChecks: {
            "ETag fuerte opaca": strongEtag,
            "Location del recurso creado": (response, data) =>
              header(response, "Location") === `/api/v1/reports/${data.reportId}`,
          },
        }
      ),
      "Alta fallida; no se repite el POST. Comprobar posibles residuos en la BD de pruebas."
    );
    const id = created.data.reportId;
    const path = `/reports/${id}`;
    const current = required(
      request(
        identity,
        "GET",
        path,
        "/reports/{reportId}",
        "detail",
        (data) => reportDetail(data, id, identity.subject) && data.status === "REPORTED",
        { extraChecks: { "ETag fuerte opaca": strongEtag } }
      ),
      "Detalle no disponible; se conserva la incidencia creada."
    );
    const description = `Corrección sintética ${runId}-${__VU}-${__ITER}`;
    required(
      request(
        identity,
        "PATCH",
        path,
        "/reports/{reportId}",
        "patch",
        (data) =>
          reportDetail(data, id, identity.subject) &&
          data.description === description &&
          data.status === "REPORTED" &&
          data.version > current.data.version,
        {
          body: { description },
          headers: { "If-Match": header(current.response, "ETag") },
          extraChecks: {
            "ETag fuerte opaca": strongEtag,
            "ETag actualizada": (response) => header(response, "ETag") !== header(current.response, "ETag"),
          },
        }
      ),
      "PATCH fallido (412 indica carrera); no se reintenta ni se oculta el conflicto."
    );
    // Un GET válido aún puede no contener los dos hechos. No repetir POST ni PATCH.
    for (let attempt = 0; attempt < 30; attempt++) {
      const history = required(request(identity, "GET", path + "/history?pageSize=20",
        "/reports/{reportId}/history", "history",
        data => cursorPage(data, 20, item => historyItem(item, identity.subject))), "Historial no disponible.");
      const items = history.data.data;
      if (items.length === 2 && items[0].id !== items[1].id && history.data.pagination.nextCursor === null &&
          ["CREATED", "UPDATED"].every((type, i) => items.some(item =>
            item.eventType === type && item.details.version === String(i) && item.actor?.id === identity.subject))) return;
      sleep(1);
    }
    exec.test.abort("Historial sin los eventos esperados en el plazo de entrega.");
  });
}
