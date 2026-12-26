import { useState } from "react";
import { View } from "react-native";
import { useAction, useResource } from "@/services/hooks";
import { useSession } from "@/services/session";
import { ApiError } from "@/services/http";
import { useUnsavedChanges } from "@/services/form-guard";
import { day, shortId } from "@/services/format";
import { selected } from "@/services/validation";
import { incidentHref } from "@/services/navigation";
import type { Candidate, Incident, Report, ReassociationRequest } from "@/types/operations";
import { c, layout as l } from "@/design/tokens";
import {
  Badge,
  Button,
  Caption,
  ConfirmationDialog,
  Copy,
  Empty,
  Group,
  Heading,
  Nav,
  Notice,
  Panel,
  Row,
} from "@/components/ui";
import { Data, Feedback, Refresh } from "@/components/data";
import { Field } from "@/components/forms";
import { CatalogSelect } from "@/components/select-resource";
import { Column, Line, Lines } from "@/components/lines";
import { IncidentBadge } from "@/components/status";
import { asText } from "../territory/coordinates";
import { needsCategory, reassociation, reasons } from "./review-model";

export function Duplicates({
  report,
  source,
  reload,
  done,
}: {
  report: Report;
  source: Incident;
  reload: () => void;
  done: (report: Report) => void;
}) {
  const { api } = useSession();
  const path = "/reports/" + report.reportId;
  const list = useResource<Candidate[]>(path + "/duplicate-candidates");
  const [uuid, setUuid] = useState("");
  const [targetId, open] = useState("");
  const [categoryId, setCategory] = useState("");
  const target = useResource<Incident>(targetId ? "/incidents/" + targetId : null);
  const action = useAction();
  const [pending, confirm] = useState<ReassociationRequest>();
  const guard = useUnsavedChanges(!!categoryId || uuid !== targetId);
  const choose = (value: string) =>
    action.run(async () => {
      const id = selected(value.trim(), "otra incidencia mediante su UUID");
      if (id === source.incidentId) throw new Error("Este reporte ya pertenece a esa incidencia.");
      setCategory("");
      setUuid(id);
      open(id);
      if (targetId === id) target.reload();
    });
  const merge = () =>
    action.run(async () => {
      if (!pending) return;
      confirm(undefined);
      const result = await api<Report>(path + "/incident", { method: "PUT", body: pending });
      guard.saved();
      done(result.data);
    });
  const check = (item: Incident) =>
    action.run(async () => confirm(reassociation(report, source, item, categoryId)));
  const blocked = action.error instanceof ApiError && (action.error.uncertain || action.error.conflict);
  return (
    <Group>
      <Heading>Asociar a otra incidencia</Heading>
      <Copy>
        Las sugerencias comparan reportes a un máximo de 250 m. Comprueba los dos expedientes antes de cambiar
        la asociación.
      </Copy>
      <View style={l.spread}>
        <Heading level={3}>Posibles duplicados</Heading>
        <Refresh {...list} />
      </View>
      <Data resource={list}>
        {(items) =>
          items.length ? (
            <Lines>
              {items.map((item) => (
                <Line
                  key={item.candidateIncidentId}
                  selected={item.candidateIncidentId === targetId}
                  onPress={() => choose(item.candidateIncidentId)}
                  label={"Comparar incidencia " + shortId(item.candidateIncidentId)}
                >
                  <Column>
                    <Row>
                      <Copy variant="button" color={c.ink}>
                        #{shortId(item.candidateIncidentId)}
                      </Copy>
                      <Badge kind="info">Puntuación {item.score.toLocaleString("es-ES")}</Badge>
                    </Row>
                    <Caption>{item.reasons.map((reason) => reasons[reason]).join(" · ")}</Caption>
                    <Caption>
                      {item.distanceMeters.toFixed(1)} m · {item.differenceHours.toFixed(1)} h de diferencia ·{" "}
                      {item.nonRejectedCount} sin rechazar
                    </Caption>
                  </Column>
                </Line>
              ))}
            </Lines>
          ) : (
            <Empty
              icon="search"
              title="No se han encontrado candidatos cercanos"
              hint="Si conoces la incidencia, puedes consultar su identificador."
            />
          )
        }
      </Data>
      <Field
        label="ID de incidencia de destino"
        autoCapitalize="none"
        autoCorrect={false}
        value={uuid}
        onChange={setUuid}
        placeholder="UUID completo"
        onSubmitEditing={() => choose(uuid)}
      />
      <Row>
        <Button label="Consultar destino" kind="secondary" icon="search" onPress={() => choose(uuid)} />
      </Row>
      {targetId === uuid ? (
        <Data resource={target}>
          {(item) => (
            <Panel>
              <Heading level={3}>Compara las ubicaciones</Heading>
              <Caption selectable>Reporte · {asText(report.location.coordinates)}</Caption>
              <Caption selectable>
                Origen · {asText(source.location.coordinates)} · versión {source.version}
              </Caption>
              <Caption selectable>
                Destino · {asText(item.location.coordinates)} · versión {item.version}
              </Caption>
              <Copy selectable>{item.title}</Copy>
              <Row>
                <IncidentBadge status={item.status} />
                <Badge>{item.category?.name ?? "Sin categoría"}</Badge>
              </Row>
              <Caption>
                {day(item.createdAt)} · {item.reportCount} reportes · {item.validatedReportCount} validados
              </Caption>
              <Row>
                <Nav
                  label="Ver expediente de destino"
                  kind="quiet"
                  href={incidentHref(item.incidentId, "/reports/" + report.reportId)}
                  end="arrow-up-right"
                />
              </Row>
              {item.status === "RESOLVED" || item.status === "CLOSED" ? (
                <Notice kind="warning">El destino ya no admite reportes.</Notice>
              ) : (
                <>
                  {needsCategory(report, item) ? (
                    <CatalogSelect
                      kind="categories"
                      value={categoryId}
                      onChange={setCategory}
                      label="Categoría de destino"
                      placeholder="Selecciona una categoría activa"
                    />
                  ) : null}
                  <Button
                    label="Cambiar asociación"
                    icon="arrow-right-left"
                    busy={action.busy}
                    disabled={blocked || target.refreshing}
                    onPress={() => check(item)}
                  />
                </>
              )}
            </Panel>
          )}
        </Data>
      ) : null}
      <Feedback action={action} />
      {blocked ? (
        <Row>
          <Button
            label="Volver a consultar los expedientes"
            kind="secondary"
            onPress={() => {
              reload();
              target.reload();
              list.reload();
              action.clear();
            }}
          />
        </Row>
      ) : null}
      <ConfirmationDialog
        visible={!!pending}
        title="¿Cambiar la asociación?"
        confirmLabel="Asociar reporte"
        onCancel={() => confirm(undefined)}
        onConfirm={merge}
        message={
          "El reporte se trasladará de #" +
          shortId(source.incidentId) +
          " a #" +
          shortId(targetId) +
          ". La incidencia de origen dejará de estar disponible. Se conservará el historial del reporte."
        }
      />
    </Group>
  );
}
