import { useState } from "react";
import { View } from "react-native";
import { Image } from "expo-image";
import { useActor } from "@/services/session";
import { permissions } from "@/services/permissions";
import { createdRange } from "@/services/dates";
import { uuid } from "@/services/validation";
import { reportLabels } from "@/services/format";
import type { ReportSummary } from "@/types/operations";
import { useCursorList, usePage, useViewState } from "@/services/hooks";
import { createReportHref } from "@/services/navigation";
import { c, layout as l, useSize } from "@/design/tokens";
import { Button, Copy, Empty, Group, Heading, Nav, Notice, Panel, Row, Title } from "@/components/ui";
import { ListData, Refresh } from "@/components/data";
import { Cell, Columns, Choices, Field, options } from "@/components/forms";
import { DateField } from "@/components/date-field";
import { Restricted } from "@/components/access";
import { ReportRows } from "./rows";

export function MyReports() {
  const { compact, bodyWidth, desktop } = useSize();
  const list = useCursorList<ReportSummary>("/reports/mine", {}, "business", "mine");
  return (
    <Group gap={compact ? 20 : 28}>
      <Panel
        flush
        style={{ flexDirection: "row", backgroundColor: c.rail, borderWidth: 0, overflow: "hidden" }}
      >
        <Group
          gap={12}
          style={[l.fill, { padding: compact ? 22 : 32, alignItems: "flex-start", justifyContent: "center" }]}
        >
          <Heading level={1} color={c.paper}>
            Mis reportes
          </Heading>
          <Copy color={c.railText} style={{ maxWidth: 470 }}>
            Consulta la respuesta del Ayuntamiento y completa la información que te hayan pedido.
          </Copy>
          {desktop ? null : (
            <Nav
              href={createReportHref()}
              label="Nuevo reporte"
              kind="sun"
              icon="plus"
              style={{ marginTop: 6 }}
            />
          )}
        </Group>
        {bodyWidth > 760 ? (
          <View style={{ width: "40%" }}>
            <Image
              source={require("../../../assets/images/malaga.webp")}
              style={{ height: "100%", width: "100%", position: "absolute" }}
              contentFit="cover"
              contentPosition={{ top: "48%" }}
              accessible={false}
              accessibilityLabel=""
            />
          </View>
        ) : null}
      </Panel>
      <Group gap={14}>
        <View style={l.spread}>
          <Heading>Enviados</Heading>
          <Refresh reload={list.reset} refreshing={list.refreshing} />
        </View>
        <ListData
          list={list}
          empty={
            <Panel>
              <Empty
                icon="send"
                title="Todavía no has enviado reportes"
                hint="Cuando comuniques un problema podrás seguirlo desde aquí."
              />
            </Panel>
          }
        >
          {(items) => <ReportRows items={items} from="/reports" />}
        </ListData>
      </Group>
    </Group>
  );
}
const empty = { status: "", incidentId: "", from: "", to: "" };
export function ReviewQueue() {
  return (
    <Restricted allowed={permissions(useActor()).staff}>
      <Queue />
    </Restricted>
  );
}
function Queue() {
  const [filters, setFilters] = useViewState("review-filters", empty);
  const [draft, setDraft] = useState(filters);
  const [open, setOpen] = useState(false);
  const [error, setError] = useState("");
  const list = usePage<ReportSummary>(
    "/reports",
    { status: filters.status, incidentId: filters.incidentId, ...createdRange(filters.from, filters.to) },
    "review-page"
  );
  const extra = !!(filters.incidentId || filters.from || filters.to);
  const apply = (newFilters: typeof empty) => {
    try {
      const incidentId = newFilters.incidentId.trim();
      if (incidentId && !uuid(incidentId))
        throw new Error("Introduce el identificador completo de la incidencia.");
      createdRange(newFilters.from, newFilters.to);
      setFilters({ ...newFilters, incidentId });
      list.navigation.reset();
      setError("");
      setOpen(false);
    } catch (error) {
      setError((error as Error).message);
    }
  };
  return (
    <Group gap={20}>
      <Title description="Examina cada aviso antes de tramitar su incidencia." action={<Refresh {...list} />}>
        Revisión de reportes
      </Title>
      <View style={l.spread}>
        <Choices
          label="Estado"
          value={filters.status}
          onChange={(status) => {
            apply({ ...filters, status });
            setDraft({ ...filters, status });
          }}
          items={[{ value: "", label: "Todos" }, ...options(reportLabels)]}
        />
        <Button
          kind="secondary"
          label={extra ? "Filtros activos" : "Más filtros"}
          icon="sliders-horizontal"
          expanded={open}
          onPress={() => {
            setDraft(filters);
            setOpen(!open);
            setError("");
          }}
        />
      </View>
      {open ? (
        <Panel>
          <Columns>
            <Cell basis={285}>
              <Field
                label="ID de incidencia"
                autoCapitalize="none"
                autoCorrect={false}
                value={draft.incidentId}
                onChange={(incidentId) => setDraft({ ...draft, incidentId })}
                placeholder="UUID completo"
              />
            </Cell>
            <Cell>
              <DateField
                label="Desde (hora local)"
                value={draft.from}
                onChange={(from) => setDraft({ ...draft, from })}
              />
            </Cell>
            <Cell>
              <DateField
                label="Hasta (hora local)"
                value={draft.to}
                onChange={(to) => setDraft({ ...draft, to })}
              />
            </Cell>
          </Columns>
          {error ? <Notice kind="danger">{error}</Notice> : null}
          <Row>
            <Button label="Aplicar filtros" onPress={() => apply(draft)} />
            <Button label="Limpiar" kind="quiet" onPress={() => apply(empty)} />
          </Row>
        </Panel>
      ) : extra ? (
        <Row>
          <Copy>
            {[
              filters.incidentId && "Incidencia " + filters.incidentId,
              filters.from && "Desde " + filters.from,
              filters.to && "Hasta " + filters.to,
            ]
              .filter(Boolean)
              .join(" · ")}
          </Copy>
          <Button label="Quitar filtros" kind="quiet" icon="x" onPress={() => apply(empty)} />
        </Row>
      ) : null}
      <ListData
        list={list}
        empty={
          <Panel>
            <Empty title="No hay reportes en esta selección" hint="Prueba con otros filtros.">
              <Button label="Ver todos" kind="secondary" onPress={() => apply(empty)} />
            </Empty>
          </Panel>
        }
      >
        {(items) => <ReportRows items={items} from="/review" />}
      </ListData>
    </Group>
  );
}
