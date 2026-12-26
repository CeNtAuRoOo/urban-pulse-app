import { useState } from "react";
import { useLocalSearchParams, useRouter } from "expo-router";
import { View } from "react-native";
import { useActor, useSession } from "@/services/session";
import { permissions } from "@/services/permissions";
import { useUnsavedChanges } from "@/services/form-guard";
import { useAction, useResource } from "@/services/hooks";
import { ApiError, strongTag, type ApiResponse } from "@/services/http";
import { reportHref, returnTarget } from "@/services/navigation";
import type { Report, Incident } from "@/types/operations";
import { c, layout as l, useSize } from "@/design/tokens";
import { Back, Button, Caption, Copy, Group, Heading, Nav, Notice, Panel, Row, Title } from "@/components/ui";
import { Field } from "@/components/forms";
import { CatalogSelect } from "@/components/select-resource";
import { Failure, Feedback } from "@/components/data";
import { LocationFields } from "../territory/location";
import { asText } from "../territory/coordinates";
import { categoryEditable, newReport, rebaseReport, reportFields, updateReport } from "./report-form";

export function CreateReport() {
  const { from } = useLocalSearchParams();
  const router = useRouter();
  const { inform } = useSession();
  const target = returnTarget(from);
  return (
    <Group gap={16}>
      <Back {...target} />
      <Title description="Señala dónde ocurre y explica qué necesita atención.">Nuevo reporte</Title>
      <ReportEditor
        onSaved={(item) => {
          inform(
            "Reporte enviado. Ya puedes añadir fotografías y consultar el seguimiento.",
            "/reports/" + item.reportId
          );
          router.replace(reportHref(item.reportId, target.href.toString()));
        }}
      />
    </Group>
  );
}
export function ReportEditor({
  snapshot,
  onSaved,
  onCancel,
}: {
  snapshot?: ApiResponse<Report>;
  onSaved: (report: Report) => void;
  onCancel?: () => void;
}) {
  const actor = useActor();
  const { api } = useSession();
  const { bodyWidth } = useSize();
  const [base, setBase] = useState(snapshot);
  const [compared, compare] = useState<ApiResponse<Report>>();
  const current = base?.data;
  const resource = current ? "/reports/" + current.reportId : "/reports";
  const { staff } = permissions(actor);
  const parent = useResource<Incident>(staff && current ? "/incidents/" + current.incidentId : null);
  const allow = !current || categoryEditable(current, staff, parent.data);
  const [form, set] = useState(() => reportFields(current));
  const guard = useUnsavedChanges(JSON.stringify(form) !== JSON.stringify(reportFields(current)));
  const action = useAction(),
    recovery = useAction();
  const [rebased, mark] = useState(false);
  const failed = action.error instanceof ApiError ? action.error : null;
  const conflict = failed?.conflict || failed?.uncertain;
  const stale = current && !strongTag(base?.etag ?? null);
  const submit = () =>
    action.run(async () => {
      const body = current ? updateReport(form, current, allow) : newReport(form);
      if (current && !strongTag(base?.etag ?? null)) throw new ApiError(428, "IF_MATCH_REQUIRED");
      const result = await api<Report>(resource, {
        method: current ? "PATCH" : "POST",
        body,
        etag: base?.etag ?? undefined,
      });
      guard.saved();
      onSaved(result.data);
    });
  const reload = () =>
    recovery.run(async () => {
      const fresh = await api<Report>(resource);
      compare(fresh);
      parent.reload();
    });
  function keep() {
    if (!compared || !current) return;
    set(rebaseReport(current, compared.data, form));
    setBase(compared);
    compare(undefined);
    mark(true);
    action.clear();
  }
  const split = !current && bodyWidth > 930;
  return (
    <Group gap={18}>
      <Panel>
        <View style={{ flexDirection: split ? "row" : "column", gap: split ? 32 : 22 }}>
          <Group gap={19} style={split ? l.fill : null}>
            <Heading variant="subhead">Datos del reporte</Heading>
            <Field
              label="Título"
              value={form.title}
              onChange={(title) => set({ ...form, title })}
              limit={150}
              placeholder="Ej. Farola apagada en el paseo"
              hint="Entre 5 y 150 caracteres."
            />
            <Field
              label="Descripción"
              value={form.description}
              onChange={(description) => set({ ...form, description })}
              multiline
              limit={5000}
              placeholder="Describe el problema y aporta referencias para localizarlo."
              hint="Al menos 10 caracteres. Evita incluir datos personales."
            />
            {allow ? (
              <CatalogSelect
                kind="categories"
                label="Categoría sugerida (opcional)"
                placeholder="Sin categoría"
                value={form.categoryId}
                onChange={(categoryId) => set({ ...form, categoryId })}
              />
            ) : (
              <>
                {parent.error ? <Failure error={parent.error} retry={parent.reload} /> : null}
                <Caption>La categoría se conserva en la incidencia asociada.</Caption>
              </>
            )}
            {!current ? (
              <Notice>
                Después de enviar el reporte podrás añadir hasta cinco fotografías desde el detalle.
              </Notice>
            ) : (
              <Caption>
                Corregir la ubicación del reporte no mueve el punto operativo de la incidencia.
              </Caption>
            )}
          </Group>
          <Group style={split ? { flex: 1.15, minWidth: 0 } : null}>
            <LocationFields value={form.position} onChange={(position) => set({ ...form, position })} />
          </Group>
        </View>
        <View style={l.rule} />
        {stale ? (
          <Notice kind="warning">
            Falta la etiqueta de versión del reporte. Consulta la versión actual para poder guardar.
          </Notice>
        ) : null}
        <Feedback action={action} />
        {current && (conflict || stale) ? (
          <Group>
            <Row>
              <Button
                label="Consultar la versión actual"
                icon="refresh-cw"
                kind="secondary"
                busy={recovery.busy}
                onPress={reload}
              />
            </Row>
            <Feedback action={recovery} />
            {compared ? (
              <Group gap={12} style={{ padding: 14, backgroundColor: c.wash }}>
                <Heading level={3}>Versión actual en el servidor</Heading>
                <Copy selectable variant="button">
                  {compared.data.title}
                </Copy>
                <Copy selectable>{compared.data.description}</Copy>
                <Caption>
                  {compared.data.category?.name ?? "Sin categoría"} ·{" "}
                  {asText(compared.data.location.coordinates)}
                </Caption>
                {permissions(actor, compared.data).edit && strongTag(compared.etag) ? (
                  <>
                    <Copy>
                      Se conservarán los campos de tu borrador que hayas editado. Comprueba los demás antes de
                      volver a guardar.
                    </Copy>
                    <Row>
                      <Button label="Revisar mi borrador" onPress={keep} />
                    </Row>
                  </>
                ) : (
                  <Notice kind="warning">
                    La corrección ya no está disponible. Conserva el texto que necesites antes de salir.
                  </Notice>
                )}
              </Group>
            ) : null}
          </Group>
        ) : null}
        {!current && failed?.uncertain ? (
          <Nav href="/reports" kind="secondary" label="Comprobar mis reportes" />
        ) : null}
        {rebased ? (
          <Notice kind="warning">
            Borrador actualizado con los datos actuales. Revisa todos los campos antes de confirmar.
          </Notice>
        ) : null}
        <Row>
          <Button
            label={current ? (rebased ? "Confirmar corrección" : "Guardar corrección") : "Enviar reporte"}
            icon={current ? "check" : "send"}
            busy={action.busy}
            disabled={!!(stale || conflict || parent.loading)}
            onPress={submit}
          />
          {onCancel ? (
            <Button
              label="Cancelar"
              kind="quiet"
              disabled={action.busy}
              onPress={() => guard.discard(onCancel)}
            />
          ) : null}
        </Row>
      </Panel>
    </Group>
  );
}
