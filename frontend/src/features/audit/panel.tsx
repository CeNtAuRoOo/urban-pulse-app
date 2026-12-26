import { useState } from "react";
import { View } from "react-native";
import { useActor } from "@/services/session";
import { permissions } from "@/services/permissions";
import { useCursorList, useResource, useViewState } from "@/services/hooks";
import type { AuditEvent, Statistics } from "@/types/audit";
import { layout as l, useSize } from "@/design/tokens";
import { Button, Caption, Empty, Group, Heading, Notice, Panel, Row, Title } from "@/components/ui";
import { Data, Failure, ListData, Refresh } from "@/components/data";
import { Restricted } from "@/components/access";
import { Cell, Columns, Choices, Field, options } from "@/components/forms";
import { DateField } from "@/components/date-field";
import { auditQuery, emptyFilters, recent, type Filters } from "./filters";
import { AuditRows } from "./events";
import { Breakdown } from "./statistics";

export function Audit() {
  return (
    <Restricted allowed={permissions(useActor()).audit}>
      <Dashboard />
    </Restricted>
  );
}
function Dashboard() {
  const { bodyWidth, compact } = useSize(),
    side = bodyWidth > 1020,
    narrow = bodyWidth < 360;
  const [filters, save] = useViewState("audit-filters", recent());
  const [draft, set] = useState(filters);
  const [tab, display] = useViewState("audit-tab", "events");
  const [advanced, toggle] = useState(false);
  const [error, fail] = useState("");
  const query = auditQuery(filters, false);
  const events = useCursorList<AuditEvent>("/audit-events", query, "audit", "audit-page");
  let rangeError: unknown;
  try {
    auditQuery(filters, true);
  } catch (error) {
    rangeError = error;
  }
  const stats = useResource<Statistics>(rangeError ? null : "/audit-statistics", query, "audit");
  function apply(next: Filters) {
    try {
      auditQuery(next, false);
      save(next);
      set(next);
      fail("");
      toggle(false);
      display("events");
      if (JSON.stringify(next) === JSON.stringify(filters)) {
        events.reset();
        stats.reload();
      }
    } catch (error) {
      fail((error as Error).message);
      toggle(true);
    }
  }
  const input = (key: keyof Filters) => ({
    value: draft[key],
    onChange: (value: string) => set({ ...draft, [key]: value }),
  });
  const count = Object.entries(filters).filter(
    ([key, value]) => value && key !== "fromDate" && key !== "toDate"
  ).length;
  const list = (
    <Group gap={14}>
      <View style={l.spread}>
        <Heading>Eventos</Heading>
        <Refresh reload={events.reset} refreshing={events.refreshing} />
      </View>
      <ListData
        list={events}
        empty={
          <Panel>
            <Empty icon="scan-search" title="No se han recibido eventos para estos filtros" />
          </Panel>
        }
      >
        {(rows) => <AuditRows rows={rows} />}
      </ListData>
    </Group>
  );
  const chart = (
    <Group gap={14}>
      <View style={l.spread}>
        <Heading>Estadísticas</Heading>
        {rangeError ? null : <Refresh {...stats} />}
      </View>
      {rangeError ? (
        <Panel>
          <Failure error={rangeError} />
          <Button label="Usar los últimos 31 días" onPress={() => apply({ ...filters, ...recentDays() })} />
        </Panel>
      ) : (
        <Data resource={stats}>
          {(data) => <Breakdown data={data} onFilter={(values) => apply({ ...filters, ...values })} />}
        </Data>
      )}
    </Group>
  );
  return (
    <Group gap={20}>
      <Title description="Consulta los hechos recibidos por auditoría. Los cambios recientes pueden tardar en aparecer.">
        Auditoría
      </Title>
      <Panel>
        <Columns>
          <Cell basis={compact ? 138 : 205}>
            <DateField label="Desde (UTC)" {...input("fromDate")} />
          </Cell>
          <Cell basis={compact ? 138 : 205}>
            <DateField label="Hasta (UTC)" {...input("toDate")} />
          </Cell>
          <Row style={{ alignSelf: "flex-end", maxWidth: "100%" }}>
            <Button
              icon={narrow ? undefined : "sliders-horizontal"}
              kind="secondary"
              label={count ? "Filtros (" + count + ")" : "Más filtros"}
              expanded={advanced}
              onPress={() => toggle(!advanced)}
            />
            {advanced ? null : (
              <Button icon={narrow ? undefined : "search"} label="Consultar" onPress={() => apply(draft)} />
            )}
          </Row>
        </Columns>
        {advanced ? (
          <Group>
            <Columns>
              <Cell>
                <Field label="Hora inicial UTC" placeholder="00:00:00" {...input("startTime")} />
              </Cell>
              <Cell>
                <Field label="Hora final UTC" placeholder="23:59:59.999999" {...input("endTime")} />
              </Cell>
              <Cell>
                <Field
                  label="Acción"
                  placeholder="REPORT_CREATED"
                  autoCapitalize="characters"
                  autoCorrect={false}
                  {...input("action")}
                />
              </Cell>
              <Cell>
                <Field
                  label="Tipo de recurso"
                  placeholder="REPORT"
                  autoCapitalize="characters"
                  autoCorrect={false}
                  {...input("resourceType")}
                />
              </Cell>
            </Columns>
            <Columns>
              <Cell basis={295}>
                <Field
                  label="ID de recurso"
                  autoCapitalize="none"
                  autoCorrect={false}
                  {...input("resourceId")}
                />
              </Cell>
              <Cell basis={295}>
                <Field
                  label="ID de actor"
                  placeholder="UUID"
                  autoCapitalize="none"
                  autoCorrect={false}
                  {...input("actorId")}
                />
              </Cell>
              <Cell basis={295}>
                <Field
                  label="ID de reporte"
                  placeholder="UUID"
                  autoCapitalize="none"
                  autoCorrect={false}
                  {...input("reportId")}
                />
              </Cell>
              <Cell basis={295}>
                <Field
                  label="ID de incidencia"
                  placeholder="UUID"
                  autoCapitalize="none"
                  autoCorrect={false}
                  {...input("incidentId")}
                />
              </Cell>
            </Columns>
            {error ? <Notice kind="danger">{error}</Notice> : null}
            <Row>
              <Button label="Consultar" icon="search" onPress={() => apply(draft)} />
              <Button label="Sin filtros" kind="secondary" onPress={() => apply(emptyFilters)} />
              <Button label="Últimos 31 días" kind="quiet" onPress={() => apply(recent())} />
            </Row>
          </Group>
        ) : null}
        <View style={l.spread}>
          <Caption>Las estadísticas admiten hasta 31 fechas UTC, ambas incluidas.</Caption>
          {count && !advanced ? (
            <Button
              label="Quitar filtros adicionales"
              kind="quiet"
              icon="x"
              onPress={() => apply({ ...emptyFilters, fromDate: filters.fromDate, toDate: filters.toDate })}
            />
          ) : null}
        </View>
        {JSON.stringify(draft) !== JSON.stringify(filters) ? (
          <Caption>Hay filtros sin aplicar. Pulsa Consultar para actualizar los datos.</Caption>
        ) : null}
      </Panel>
      {side ? (
        <View style={{ flexDirection: "row", alignItems: "flex-start", gap: 24 }}>
          <View style={l.fill}>{list}</View>
          <View style={{ width: 354 }}>{chart}</View>
        </View>
      ) : (
        <>
          <Choices
            label="Auditoría"
            value={tab}
            items={options({ events: "Eventos", stats: "Estadísticas" })}
            onChange={display}
          />
          {tab === "events" ? list : chart}
        </>
      )}
    </Group>
  );
}
function recentDays() {
  const { fromDate, toDate } = recent();
  return { fromDate, toDate, startTime: "", endTime: "" };
}
