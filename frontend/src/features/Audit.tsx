import { useState } from "react";
import { Text, View } from "react-native";
import { Body, Button, CursorPager, DataList, Details, Field, Heading, PageHeading, Panel, QueryState, Row, Stack, date, styles } from "../components/ui";
import { colors, displayFont } from "../design/tokens";
import { useCursorList, useResource } from "../services/hooks";
import { auditDates, auditRangeError } from "../services/audit-dates";
import type { AuditEvent, Statistics } from "../types/audit";

const fields = {
  action: "Acción", actorId: "Actor (UUID)", reportId: "Reporte (UUID)", incidentId: "Incidencia (UUID)",
  fromDate: "Desde (UTC)", toDate: "Hasta (UTC)",
};
type Filters = Partial<Record<keyof typeof fields, string>>;
const keys = Object.keys(fields) as (keyof typeof fields)[];

function FilterForm({ initial, apply }: { initial: Filters; apply: (next: Filters) => void }) {
  const [values, setValues] = useState(initial);
  const [errors, setErrors] = useState<Filters>({});
  function submit() {
    const next: Filters = {}, issues: Filters = {};
    for (const key of keys) {
      const value = values[key]?.trim();
      if (!value) continue;
      if (key.endsWith("Id") && !/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(value))
        issues[key] = "Escribe el UUID completo, con guiones.";
      if (key.endsWith("Date") && (!/^\d{4}-\d{2}-\d{2}$/.test(value) || !Number.isFinite(Date.parse(value)) ||
          new Date(value).toISOString().slice(0, 10) !== value)) issues[key] = "Usa una fecha válida: AAAA-MM-DD.";
      next[key] = key === "action" ? value.toUpperCase() : value.toLowerCase();
    }
    const rangeError = auditRangeError(next.fromDate, next.toDate);
    if (!issues.fromDate && !issues.toDate && rangeError) issues.toDate = rangeError;
    setErrors(issues);
    if (!Object.keys(issues).length) apply(next);
  }
  return <Stack>
    <Row>{keys.map(key => <View key={key} style={{flexGrow: 1, flexBasis: 260, minWidth: 0}}>
      <Field label={fields[key]} value={values[key] ?? ""} error={errors[key]} autoCorrect={false}
        placeholder={key.endsWith("Date") ? "AAAA-MM-DD" : key === "action" ? "REPORT_CREATED" : undefined}
        maxLength={key === "action" ? 80 : 36} onSubmitEditing={submit}
        onChangeText={value => setValues(old => ({...old, [key]: value}))} />
    </View>)}</Row>
    <Row><Button onPress={submit}>Aplicar filtros</Button><Button secondary onPress={() => apply(auditDates())}>Limpiar filtros</Button></Row>
  </Stack>;
}

function Totals({ stats }: { stats: Statistics }) {
  const groups = [...stats.byAction].sort((a,b) => b.count - a.count);
  const largest = groups[0]?.count || 1;
  return <Row>
    <View style={{ flexBasis: 210, gap: 4 }}>
      <Text style={{fontFamily: displayFont, fontWeight: "700", fontSize: 44, color: colors.ink}}>{stats.totalEvents.toLocaleString("es-ES")}</Text>
      <Body>Acontecimientos</Body>
    </View>
    {!!groups.length && <View style={{flexBasis: 420, flexGrow: 1, flexShrink: 1, maxWidth: "100%", minWidth: 0, gap: 12}}>
      <Heading>{groups.length > 5 ? "Acciones más frecuentes" : "Por acción"}</Heading>
      {groups.slice(0,5).map(({key,count}) => <View key={key} style={{gap: 5}}>
        <View style={{flexDirection: "row", alignItems: "center", gap: 12}}>
          <Text selectable style={[styles.text,{flex:1}]}>{key}</Text><Body>{count.toLocaleString("es-ES")}</Body>
        </View>
        <View style={{backgroundColor: colors.tint, borderRadius: 4}}>
          <View style={{width: `${100 * count / largest}%`, height: 9, backgroundColor: colors.primary, borderRadius: 4}} />
        </View>
      </View>)}
    </View>}
  </Row>;
}

function Detail({ id }: { id: string }) {
  const query = useResource<AuditEvent>("/audit-events/" + id, undefined, "audit");
  const event = query.result?.data;
  return <Stack style={{padding: 16, backgroundColor: colors.canvas}}>
    <QueryState {...query} />
    {event && <Details entries={[
      ["Acontecimiento", event.id], ["Fecha efectiva", event.occurredAt], ["Recibido", event.receivedAt],
      ["Versión de esquema", String(event.schemaVersion)], ["Correlación", event.requestId],
      ["Reporte", event.reportId], ["Incidencia", event.incidentId], ...Object.entries(event.details),
    ]} />}
  </Stack>;
}

export function Audit() {
  const [filters, setFilters] = useState<Filters>(() => auditDates());
  const [open, setOpen] = useState(false);
  const [selected, select] = useState<string>();
  const query = { ...filters, fromDate: filters.fromDate && filters.fromDate + "T00:00:00Z",
    toDate: filters.toDate && filters.toDate + "T23:59:59.999999Z" };
  const stats = useResource<Statistics>("/audit-statistics", query, "audit");
  const events = useCursorList<AuditEvent>("/audit-events", {...query, pageSize: 10}, "audit");
  const results = events.result?.data;
  const count = Object.keys(filters).length;
  return <>
    <PageHeading title="Auditoría">
      <Button icon="refresh-cw" disabled={events.loading || stats.loading}
        onPress={() => {select(undefined); stats.reload(); events.reset(); events.reload();}}>Actualizar</Button>
    </PageHeading>
    <Panel><QueryState {...stats} />{stats.result && <Totals stats={stats.result.data} />}</Panel>
    <Panel>
      <View style={[styles.row, {justifyContent:"space-between"}]}>
        <Heading>Registro</Heading>
        <Button icon="filter" secondary onPress={() => setOpen(!open)}>{open ? "Ocultar filtros" : count ? "Filtros (" + count + ")" : "Filtros"}</Button>
      </View>
      {open && <FilterForm initial={filters} apply={next => {setFilters(next); select(undefined); events.reset(); setOpen(false);}} />}
      {count > 0 && !open && <Body muted>{Object.entries(filters).map(([k,v]) => fields[k as keyof Filters] + ": " + v).join(" · ")}</Body>}
      <QueryState {...events} empty={results?.data.length === 0} />
      {results && <>
        <DataList items={results.data} columns={[
          {label:"Fecha",render: e => <Body>{date(e.occurredAt)}</Body>},
          {label:"Acción",grow:1.55,render: e => <Text style={styles.text} selectable>{e.action}</Text>},
          {label:"Actor",grow:1.5,render: e => <Text style={styles.muted} selectable>{e.actorUserId ?? "Sin actor"}</Text>},
          {label:"Recurso",grow:1.65,render: e => <><Body>{e.resourceType}</Body><Text style={styles.muted} selectable>{e.resourceId}</Text></>},
          {label:"Detalle",grow:1.1,render: e => <Button secondary onPress={() => select(selected === e.id ? undefined : e.id)}>
            {selected === e.id ? "Ocultar" : "Ver detalle"}</Button>},
        ]} expanded={e => selected === e.id && <Detail id={e.id} />} />
        <CursorPager {...events.navigation} />
      </>}
    </Panel>
  </>;
}
