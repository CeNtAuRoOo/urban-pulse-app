import { useState } from "react";
import { useSession } from "@/services/session";
import { useUnsavedChanges } from "@/services/form-guard";
import { useAction } from "@/services/hooks";
import { ApiError } from "@/services/http";
import { textLength } from "@/services/validation";
import { reportLabels } from "@/services/format";
import type { Decision, Report, ReviewRequest } from "@/types/operations";
import { Button, Caption, ConfirmationDialog, Copy, Group, Heading, Notice, Row } from "@/components/ui";
import { Field, Select, options } from "@/components/forms";
import { CatalogSelect } from "@/components/select-resource";
import { Feedback } from "@/components/data";
import { reviewRequest } from "./review-model";

interface ReportTask {
  report: Report;
  done: (message: string) => void;
  reload: () => Promise<boolean>;
}
const choices: Record<Decision, string> = {
  VALIDATE: "Validar reporte",
  REQUEST_INFORMATION: "Pedir información",
  REJECT: "Rechazar reporte",
};
export function ReviewAction({ report, done, reload, respond = false }: ReportTask & { respond?: boolean }) {
  const { api } = useSession();
  const [base, setBase] = useState(report);
  const [decision, choose] = useState<Decision>(
    base.status === "AWAITING_INFORMATION" ? "REJECT" : "VALIDATE"
  );
  const [reason, setReason] = useState("");
  const first = base.validatedReportCount === 0;
  const suggestion = base.category?.active ? base.category.id : "";
  const [categoryId, setCategory] = useState(suggestion);
  const guard = useUnsavedChanges(!!reason || categoryId !== suggestion);
  const action = useAction();
  const [checked, markChecked] = useState(false);
  const [pending, confirm] = useState<ReviewRequest>();
  const changed =
    base.version !== report.version ||
    base.incidentVersion !== report.incidentVersion ||
    base.incidentId !== report.incidentId;
  const blocked = action.error instanceof ApiError && (action.error.conflict || action.error.uncertain);
  const url = "/reports/" + base.reportId;
  const label = respond ? "Enviar respuesta" : choices[decision];
  const submit = () =>
    action.run(async () => {
      markChecked(false);
      if (respond) {
        await api(url + "/information-responses", {
          method: "POST",
          body: { message: textLength(reason, 3, 2000, "Respuesta"), expectedReportVersion: base.version },
        });
        guard.saved();
        done("Respuesta enviada. El reporte vuelve a estar pendiente de revisión.");
      } else confirm(reviewRequest(base, decision, reason, categoryId));
    });
  const review = () =>
    action.run(async () => {
      if (!pending) return;
      confirm(undefined);
      await api(url + "/reviews", { method: "POST", body: pending });
      guard.saved();
      done(
        decision === "VALIDATE"
          ? "Reporte validado."
          : decision === "REQUEST_INFORMATION"
            ? "Solicitud registrada. La persona podrá responder desde su reporte."
            : "Reporte rechazado."
      );
    });
  return (
    <Group>
      <Heading>{respond ? "Responder al Ayuntamiento" : "Revisar reporte"}</Heading>
      {!respond ? (
        base.status === "AWAITING_INFORMATION" ? (
          <Notice kind="warning">
            Mientras esperas la respuesta del informante solo puedes rechazar el reporte.
          </Notice>
        ) : (
          <Select
            label="Decisión"
            value={decision}
            items={options(choices)}
            onChange={(value) => choose(value as Decision)}
          />
        )
      ) : null}
      {respond || decision !== "VALIDATE" ? (
        <>
          <Field
            label={respond ? "Respuesta" : "Motivo"}
            multiline
            limit={2000}
            value={reason}
            onChange={setReason}
            hint={
              respond
                ? "Escribe al menos 3 caracteres. Adjuntar una foto no envía la respuesta."
                : "La persona que envió el reporte podrá leer este motivo. Mínimo 3 caracteres."
            }
          />
        </>
      ) : first ? (
        <CatalogSelect
          kind="categories"
          label="Categoría de la incidencia"
          placeholder="Selecciona una categoría activa"
          value={categoryId}
          onChange={setCategory}
          hint="La primera validación establece la clasificación de toda la incidencia."
        />
      ) : (
        <Caption>
          Se conserva la clasificación actual de la incidencia
          {base.category ? " · " + base.category.name : ""}.
        </Caption>
      )}
      <Feedback action={action} />
      {blocked || changed ? (
        <Notice
          kind="warning"
          action={
            <Row>
              <Button
                kind="secondary"
                label="Actualizar detalle"
                onPress={async () => markChecked(await reload())}
              />
              {!changed && checked && action.uncertain ? (
                <Button label="Revisar el borrador" onPress={action.clear} />
              ) : null}
              {changed ? (
                <Button
                  label="Usar versión revisada"
                  onPress={() => {
                    setBase(report);
                    if (report.status === "AWAITING_INFORMATION") choose("REJECT");
                    action.clear();
                  }}
                />
              ) : null}
            </Row>
          }
        >
          Comprueba el estado actual, las versiones y la última solicitud antes de continuar.{" "}
          {reportLabels[report.status]} · versión {report.version}.
        </Notice>
      ) : null}
      <Row>
        <Button
          label={label}
          kind={!respond && decision === "REJECT" ? "danger" : "primary"}
          busy={action.busy}
          onPress={submit}
          disabled={changed || blocked}
        />
      </Row>
      {!respond ? (
        <Copy variant="small">
          Versión del reporte {base.version} · Incidencia {base.incidentVersion}
        </Copy>
      ) : null}
      <ConfirmationDialog
        visible={!!pending}
        title={label}
        danger={decision === "REJECT"}
        message={
          decision === "VALIDATE"
            ? "Se cerrará la edición del reporte y de sus fotografías."
            : decision === "REJECT"
              ? "El rechazo quedará registrado y se cerrará la edición del reporte."
              : "La solicitud quedará visible en el reporte. No se envía un correo automático."
        }
        onCancel={() => confirm(undefined)}
        confirmLabel="Confirmar decisión"
        onConfirm={review}
      />
    </Group>
  );
}
