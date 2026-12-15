import { useState } from "react";
import { View } from "react-native";
import { useLocalSearchParams } from "expo-router";
import { Body, Button, Heading, NavLink, PageHeading, Pager, Panel, QueryState, Row, date, statusNames, styles } from "../components/ui";
import { useResource } from "../services/hooks";
import type { HistoryEvent, Page } from "../types/api";
import type { ReportSummary, ReportDetail } from "../types/audit";

export function ReportRows({ items }: { items: ReportSummary[] }) {
  return <>{items.map(item => <View style={styles.divider} key={item.reportId}>
    <NavLink href={"/reports?reportId=" + item.reportId}>{item.title}</NavLink>
    <Body muted>{date(item.createdAt)} · {statusNames[item.status] ?? item.status}</Body>
  </View>)}</>;
}

export function Reports() {
  const { reportId } = useLocalSearchParams<{ reportId?: string }>();
  const [page, setPage] = useState(1);
  const list = useResource<Page<ReportSummary>>(reportId ? null : "/reports/mine", { page, pageSize: 10 });
  if (reportId) {
    if (!/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(reportId))
      return <NavLink href="/reports">Volver a mis reportes</NavLink>;
    return <Report key={reportId} reportId={reportId} />;
  }
  return <>
    <PageHeading title="Mis reportes" description="Consulta el detalle y el historial de tus reportes." />
    <Panel>
      <QueryState {...list} empty={list.result?.data.data.length === 0} />
      {list.result && <ReportRows items={list.result.data.data} />}
      {list.result && <Pager pagination={list.result.data.pagination} onPage={setPage} />}
    </Panel>
  </>;
}

function Report({ reportId }: { reportId: string }) {
  const [page, setPage] = useState(1);
  const detail = useResource<ReportDetail>("/reports/" + reportId);
  const history = useResource<Page<HistoryEvent>>("/reports/" + reportId + "/history", { page, pageSize: 20 }, "audit");
  const report = detail.result?.data;
  return <>
    <NavLink href="/reports">Volver a mis reportes</NavLink>
    <QueryState {...detail} />
    {report && <>
      <PageHeading title={report.title} description={date(report.createdAt) + " · " + (statusNames[report.status] ?? report.status)} />
      <Panel><Body>{report.description}</Body><Body muted>Reporte: {report.reportId}</Body></Panel>
      <Panel>
        <Row><Heading>Historial</Heading>
          {!history.error && <Button secondary icon="refresh-cw" disabled={history.loading} onPress={history.reload}>Actualizar historial</Button>}
        </Row>
        {history.error != null && <Body>No se ha podido cargar el historial de este reporte.</Body>}
        <QueryState {...history} />
        {history.result && <>
          <Body muted>{history.result.data.pagination.totalItems === 0 ? "Aún no hay acontecimientos visibles. " : ""}Los últimos cambios pueden tardar en aparecer.</Body>
          {history.result.data.data.map(item => <View style={styles.divider} key={item.id}>
            <Body>{item.summary}</Body>
            <Body muted>{date(item.occurredAt)}{item.actor ? " · " + item.actor.displayName : ""}</Body>
            {item.details.reason && <Body>{item.details.reason}</Body>}
            {item.details.departmentName && <Body>{item.details.departmentName}</Body>}
            {item.details.priority && <Body>Prioridad: {item.details.priority}</Body>}
          </View>)}
          <Pager pagination={history.result.data.pagination} onPage={setPage} />
        </>}
      </Panel>
    </>}
  </>;
}
