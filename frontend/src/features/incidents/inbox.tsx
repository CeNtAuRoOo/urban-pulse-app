import { useState } from "react";
import { View } from "react-native";
import { useActor } from "@/services/session";
import { permissions } from "@/services/permissions";
import { createdRange } from "@/services/dates";
import { flag, priorities, statusLabels, shortId, day } from "@/services/format";
import { incidentHref } from "@/services/navigation";
import type { Incident } from "@/types/operations";
import { usePage, useViewState } from "@/services/hooks";
import { c, layout as l, useSize } from "@/design/tokens";
import { Button, Caption, Copy, Empty, Group, Nav, Notice, Panel, Row, Title } from "@/components/ui";
import { ListData, Refresh } from "@/components/data";
import { Cell, Columns, options, Select } from "@/components/forms";
import { CatalogSelect } from "@/components/select-resource";
import { DateField } from "@/components/date-field";
import { Restricted } from "@/components/access";
import { Column, Line, Lines } from "@/components/lines";
import { IncidentBadge, PriorityMark } from "@/components/status";

const scopes = {
  global: {
    path: "/incidents",
    from: "/incidents",
    heading: "Incidencias",
    info: "Gestiona los expedientes, su prioridad y el departamento responsable.",
  },
  departmental: {
    path: "/incidents/departmental",
    from: "/departmental",
    heading: "Mi departamento",
    info: "Distribuye y supervisa el trabajo de los departamentos que coordinas.",
  },
  assigned: {
    path: "/incidents/assigned-to-me",
    from: "/assigned",
    heading: "Mi trabajo",
    info: "Asignaciones vigentes que puedes atender de forma individual o en equipo.",
  },
};
const blank = {
  status: "",
  categoryId: "",
  from: "",
  to: "",
  priority: "",
  sort: "",
  departmentId: "",
  unassigned: "",
  stage: "",
  accepted: "",
};
export function Incidents() {
  return (
    <Restricted allowed={permissions(useActor()).staff}>
      <Inbox scope="global" />
    </Restricted>
  );
}
export function Departmental() {
  return (
    <Restricted allowed={permissions(useActor()).coordination.length > 0}>
      <Inbox scope="departmental" />
    </Restricted>
  );
}
export function Assigned() {
  return (
    <Restricted allowed={permissions(useActor()).technical.length > 0}>
      <Inbox scope="assigned" />
    </Restricted>
  );
}

function Inbox({ scope }: { scope: keyof typeof scopes }) {
  const { compact, bodyWidth } = useSize();
  const column = bodyWidth > 1090 ? 280 : 215;
  const { path, from, heading, info } = scopes[scope],
    assigned = scope === "assigned",
    global = scope === "global";
  const [applied, save] = useViewState(path + "-filters", blank);
  const [form, set] = useState(applied);
  const [expand, toggle] = useState(false);
  const [error, setError] = useState("");
  const actor = useActor();
  const memberships = assigned ? permissions(actor).technical : permissions(actor).coordination;
  const list = usePage<Incident>(
    path,
    {
      status: applied.status,
      priority: applied.priority,
      sort: applied.sort,
      departmentId: applied.departmentId,
      ...(assigned
        ? { accepted: flag(applied.accepted) }
        : { categoryId: applied.categoryId, ...createdRange(applied.from, applied.to) }),
      ...(global
        ? {
            unassigned: flag(applied.unassigned),
            reviewComplete: applied.stage === "review" ? true : undefined,
            readyForRouting: applied.stage === "ready" ? true : undefined,
          }
        : {}),
    },
    path + "-page"
  );
  const count = Object.values(applied).filter(Boolean).length;
  function apply(next: typeof form) {
    try {
      createdRange(next.from, next.to);
      setError("");
      toggle(false);
      save(next);
      set(next);
      list.navigation.reset();
    } catch (error) {
      setError((error as Error).message);
    }
  }
  const input = (key: keyof typeof form) => ({
    value: form[key],
    onChange: (value: string) => set({ ...form, [key]: value }),
  });
  return (
    <Group gap={20}>
      <Title
        description={info}
        action={
          <Row>
            {!compact ? <Refresh {...list} /> : null}
            {!assigned && !compact ? <Nav label="Ver mapa" icon="map" href={"/map"} /> : null}
          </Row>
        }
      >
        {heading}
      </Title>
      <View style={l.spread}>
        <Row>
          {compact ? <Refresh {...list} /> : null}
          <Button
            label={count ? "Filtros (" + count + ")" : "Filtros"}
            kind="secondary"
            icon="sliders-horizontal"
            end={expand ? "chevron-up" : "chevron-down"}
            expanded={expand}
            onPress={() => {
              toggle(!expand);
              set(applied);
              setError("");
            }}
          />
          {count ? <Button label="Limpiar" kind="quiet" icon="x" onPress={() => apply(blank)} /> : null}
        </Row>
        {global ? (
          <Row>
            <Button
              style={{ paddingHorizontal: 10 }}
              label="Revisión completa"
              kind={applied.stage === "review" ? "primary" : "secondary"}
              onPress={() => apply({ ...blank, stage: "review" })}
            />
            <Button
              style={{ paddingHorizontal: 10 }}
              label="Listas para derivar"
              kind={applied.stage === "ready" ? "primary" : "secondary"}
              onPress={() => apply({ ...blank, stage: "ready" })}
            />
          </Row>
        ) : assigned ? (
          <Button
            label="Por aceptar"
            icon="clock-3"
            kind={applied.accepted === "false" ? "primary" : "secondary"}
            onPress={() => apply({ ...blank, accepted: "false" })}
          />
        ) : null}
      </View>
      {expand ? (
        <Panel>
          <Columns>
            <Cell basis={column}>
              <Select
                label="Estado"
                placeholder="Todos"
                items={options(
                  assigned ? { WORK_ASSIGNED: "Trabajo asignado", IN_PROGRESS: "En curso" } : statusLabels
                )}
                {...input("status")}
              />
            </Cell>
            <Cell basis={column}>
              <Select
                label="Prioridad"
                placeholder="Todas"
                items={options(priorities)}
                {...input("priority")}
              />
            </Cell>
            <Cell basis={column}>
              <Select
                label="Orden"
                placeholder={assigned ? "Última asignación" : "Más recientes"}
                items={options({ "priority,desc": "Mayor prioridad", "priority,asc": "Menor prioridad" })}
                {...input("sort")}
              />
            </Cell>
            {global ? (
              <Cell basis={column}>
                <CatalogSelect
                  kind="departments"
                  all
                  value={form.departmentId}
                  onChange={(id) => set({ ...form, departmentId: id, unassigned: "" })}
                />
              </Cell>
            ) : (
              <Cell basis={column}>
                <Select
                  label="Departamento"
                  placeholder="Todos mis departamentos"
                  items={memberships.map((m) => ({ value: m.department.id, label: m.department.name }))}
                  {...input("departmentId")}
                />
              </Cell>
            )}
            {assigned ? (
              <Cell basis={column}>
                <Select
                  label="Aceptación"
                  placeholder="Cualquiera"
                  items={options({ true: "Aceptadas", false: "Por aceptar" })}
                  {...input("accepted")}
                />
              </Cell>
            ) : (
              <>
                <Cell basis={column}>
                  <CatalogSelect kind="categories" all {...input("categoryId")} />
                </Cell>
                <Cell basis={column}>
                  <DateField label="Desde (hora local)" {...input("from")} />
                </Cell>
                <Cell basis={column}>
                  <DateField label="Hasta (hora local)" {...input("to")} />
                </Cell>
              </>
            )}
            {global ? (
              <>
                <Cell basis={column}>
                  <Select
                    label="Derivación"
                    placeholder="Cualquiera"
                    items={options({ true: "Sin departamento", false: "Con departamento" })}
                    value={form.unassigned}
                    onChange={(unassigned) => set({ ...form, unassigned, departmentId: "" })}
                  />
                </Cell>
                <Cell basis={column}>
                  <Select
                    label="Preparación"
                    placeholder="Cualquiera"
                    items={options({ review: "Revisión completa", ready: "Listas para derivar" })}
                    {...input("stage")}
                  />
                </Cell>
              </>
            ) : null}
          </Columns>
          {error ? <Notice kind="danger">{error}</Notice> : null}
          <Row>
            <Button label="Aplicar filtros" onPress={() => apply(form)} />
            <Button label="Limpiar" kind="quiet" onPress={() => apply(blank)} />
          </Row>
        </Panel>
      ) : null}
      <ListData
        list={list}
        empty={
          <Panel>
            <Empty
              icon={assigned ? "hard-hat" : "inbox"}
              title={
                count
                  ? "Sin coincidencias"
                  : assigned
                    ? "No tienes trabajo pendiente"
                    : "No hay incidencias en esta bandeja"
              }
              hint={count ? "Cambia o quita los filtros para consultar más expedientes." : undefined}
            >
              {count ? <Button label="Quitar filtros" onPress={() => apply(blank)} /> : null}
            </Empty>
          </Panel>
        }
      >
        {(items) => <IncidentRows items={items} from={from} />}
      </ListData>
    </Group>
  );
}
export function IncidentRows({ items, from }: { items: Incident[]; from: string }) {
  const { bodyWidth } = useSize();
  const full = bodyWidth >= 890,
    wide = bodyWidth > 1090,
    task = from === "/assigned";
  return (
    <Lines
      header={
        full ? (
          <>
            <Column>Incidencia</Column>
            <Column width={182}>Estado</Column>
            <Column width={112}>Prioridad</Column>
            {wide ? <Column width={170}>Departamento</Column> : null}
            <Column width={115}>{task ? "Asignación" : "Creación"}</Column>
          </>
        ) : undefined
      }
    >
      {items.map((item) => {
        const assignment = item.currentAssignment;
        const title = item.category?.name ?? "Sin categoría";
        const code = shortId(item.incidentId);
        const date = day(task && assignment ? assignment.assignedAt : item.createdAt);
        const progress = assignment
          ? (assignment.teamId ? "Equipo" : "Individual") +
            (assignment.accepted ? " · Aceptada" : " · Por aceptar")
          : "";
        return (
          <Line
            key={item.incidentId}
            href={incidentHref(item.incidentId, from)}
            label={title + " · " + statusLabels[item.status] + " · " + code}
          >
            <Column>
              <Group gap={full ? 5 : 10} style={{ width: "100%" }}>
                {!full ? (
                  <Row style={l.spread}>
                    <IncidentBadge status={item.status} />
                    <PriorityMark priority={item.priority} />
                  </Row>
                ) : null}
                <Copy variant={full ? "button" : "subhead"} color={c.ink}>
                  {title}
                </Copy>
                <Caption>
                  #{code}
                  {!wide && item.assignedDepartment ? "  ·  " + item.assignedDepartment.name : ""}
                  {!full ? "  ·  " + date : ""}
                </Caption>
                {!full && progress ? (
                  <Copy variant="label" color={c.blue}>
                    {progress}
                  </Copy>
                ) : null}
              </Group>
            </Column>
            {full ? (
              <>
                <Column width={182}>
                  <IncidentBadge status={item.status} />
                  {progress ? <Caption>{progress}</Caption> : null}
                </Column>
                <Column width={112}>
                  <PriorityMark priority={item.priority} />
                </Column>
                {wide ? (
                  <Column width={170}>
                    <Copy variant="small">{item.assignedDepartment?.name ?? "Sin departamento"}</Copy>
                  </Column>
                ) : null}
                <Column width={115}>
                  <Copy variant="small">{date}</Copy>
                  <Caption>
                    {item.validatedReportCount} validado{item.validatedReportCount === 1 ? "" : "s"}
                  </Caption>
                </Column>
              </>
            ) : null}
          </Line>
        );
      })}
    </Lines>
  );
}
