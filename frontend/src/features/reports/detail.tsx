import { useState } from "react";
import { useLocalSearchParams, useRouter } from "expo-router";
import { View } from "react-native";
import { useActor, useSession } from "@/services/session";
import { permissions } from "@/services/permissions";
import { useDetail, useResource } from "@/services/hooks";
import { useFormNavigation } from "@/services/form-guard";
import { incidentHref, reportHref, returnTarget } from "@/services/navigation";
import { decisions, when, shortId } from "@/services/format";
import type { Incident, Report, ReviewOutcome } from "@/types/operations";
import type { ApiResponse } from "@/services/http";
import { c, layout as l, useSize } from "@/design/tokens";
import {
  Back,
  Badge,
  Button,
  Caption,
  Copy,
  Fact,
  Group,
  Heading,
  Nav,
  Notice,
  Panel,
  Row,
  Split,
  Title,
} from "@/components/ui";
import { useScrollToTop } from "@/components/ScreenScroll";
import { ResourceRoute } from "@/components/access";
import { Choices } from "@/components/forms";
import { DetailData, Failure, Refresh } from "@/components/data";
import { Photos } from "@/components/Photos";
import { ReportBadge, IncidentBadge, PriorityMark } from "@/components/status";
import { PointLocation } from "../territory/location";
import { History, PublicMessages, Responses, Reviews } from "./history";
import { canMove } from "./review-model";
import { ReviewAction } from "./review";
import { Duplicates } from "./duplicates";
import { ReportEditor } from "./editor";

export function ReportDetails() {
  return <ResourceRoute>{(id) => <Detail id={id} />}</ResourceRoute>;
}
function Detail({ id }: { id: string }) {
  const { from } = useLocalSearchParams();
  const target = returnTarget(from);
  const path = "/reports/" + id;
  const report = useDetail<Report>(path);
  const guard = useFormNavigation();
  const { inform } = useSession();
  const [message, tell] = useState("");
  const top = useScrollToTop();
  const refresh = () => {
    top();
    void report.reset();
  };
  const finish = (text: string) => {
    inform("");
    tell(text);
    refresh();
  };
  return (
    <Group gap={16}>
      <View style={l.spread}>
        <Back {...target} />
        <Refresh
          reload={() =>
            guard.request(() => {
              tell("");
              refresh();
            })
          }
          refreshing={report.refreshing}
        />
      </View>
      {message ? <Notice kind="success">{message}</Notice> : null}
      <DetailData resource={report} title="Detalle del reporte">
        {(snapshot) => <Body snapshot={snapshot} refresh={report.recheck} finish={finish} />}
      </DetailData>
    </Group>
  );
}
function Body({
  snapshot,
  refresh,
  finish,
}: {
  snapshot: ApiResponse<Report>;
  refresh: () => Promise<boolean>;
  finish: (text: string) => void;
}) {
  const report = snapshot.data;
  const user = useActor();
  const { inform } = useSession();
  const router = useRouter();
  const access = permissions(user, report);
  const path = "/reports/" + report.reportId;
  const { bodyWidth } = useSize();
  const guard = useFormNavigation();
  const [tab, open] = useState("follow");
  const source = useResource<Incident>(
    access.staff && report.incidentStatus === "PENDING" && report.status !== "REJECTED"
      ? "/incidents/" + report.incidentId
      : null
  );
  const outcome = useResource<ReviewOutcome>(path + "/review-outcome");
  const tabs = [
    { value: "follow", label: "Seguimiento" },
    { value: "photos", label: "Fotografías" },
    { value: "responses", label: "Respuestas" },
  ];
  if (report.status === "VALIDATED") tabs.push({ value: "messages", label: "Comunicados" });
  if (access.staff) tabs.push({ value: "reviews", label: "Revisiones" });
  if (access.staff && canMove(report, source.data)) tabs.push({ value: "move", label: "Duplicados" });
  const edit = access.edit && tab === "edit";
  const review = access.review && tab === "review";
  const respond = access.respond && tab === "reply";
  const active = edit || review || respond || tabs.some((t) => t.value === tab) ? tab : "follow";
  const visit = (next: string) => {
    if (active !== next) guard.request(() => open(next));
  };
  const reload = () => {
    source.reload();
    outcome.reload();
    return refresh();
  };
  const latest = outcome.data?.latestReview;
  const operational = access.staff || !report.reporter;
  const aside = (
    <Panel>
      <Heading>Incidencia asociada</Heading>
      <Caption selectable>{report.incidentId}</Caption>
      {report.incidentStatus ? (
        <Row>
          <IncidentBadge status={report.incidentStatus} />
        </Row>
      ) : (
        <Caption>El seguimiento de la incidencia se habilita al validar tu reporte.</Caption>
      )}
      {report.priority ? <PriorityMark priority={report.priority} /> : null}
      {report.assignedDepartment ? (
        <Group gap={4}>
          <Caption>Departamento</Caption>
          <Copy variant="label">{report.assignedDepartment.name}</Copy>
        </Group>
      ) : null}
      {report.validatedReportCount !== undefined ? (
        <Caption>Reportes validados · {report.validatedReportCount}</Caption>
      ) : null}
      {report.resolvedAt ? <Caption>Resuelta el {when(report.resolvedAt)}</Caption> : null}
      {report.closedAt ? <Caption>Cerrada el {when(report.closedAt)}</Caption> : null}
      {access.staff ? <Caption>Versión de incidencia · {report.incidentVersion}</Caption> : null}
      {operational ? (
        <Nav
          label="Abrir incidencia"
          kind="secondary"
          end="arrow-up-right"
          href={incidentHref(report.incidentId, "/reports/" + report.reportId)}
        />
      ) : null}
      <View style={l.rule} />
      <PointLocation point={report.location.coordinates} label="Punto del reporte" />
    </Panel>
  );
  return (
    <Group gap={18}>
      <Row>
        <ReportBadge status={report.status} />
        <Caption>
          Reporte #{shortId(report.reportId)} · {when(report.createdAt)}
        </Caption>
      </Row>
      <Title>{report.title}</Title>
      {edit ? (
        <ReportEditor
          snapshot={snapshot}
          onCancel={() => open("follow")}
          onSaved={() => finish("Corrección guardada.")}
        />
      ) : (
        <>
          <Panel>
            <Copy selectable style={{ maxWidth: 820 }}>
              {report.description}
            </Copy>
            <Row style={{ gap: 16 }}>
              <Fact label="Categoría" value={report.category?.name ?? "Sin categoría"} />
              {report.reporter ? <Fact label="Informante" value={report.reporter.displayName} /> : null}
              <Fact label="Última actualización" value={when(report.updatedAt)} />
            </Row>
            <Caption selectable>
              ID de reporte · {report.reportId} · Versión {report.version}
            </Caption>
            {report.category && !report.category.active ? (
              <Row>
                <Badge kind="warning">Categoría inactiva</Badge>
              </Row>
            ) : null}
            {outcome.error ? <Failure error={outcome.error} retry={outcome.reload} /> : null}
            {latest ? (
              <Group
                gap={5}
                style={{
                  padding: 14,
                  backgroundColor: outcome.data?.informationPending ? c.amberWash : c.wash,
                  borderRadius: 10,
                }}
              >
                <Copy variant="label">
                  {decisions[latest.decision]} · {latest.responsible}
                </Copy>
                <Caption>
                  {when(latest.reviewedAt)}
                  {latest.decision === "REQUEST_INFORMATION" && !outcome.data?.informationPending
                    ? " · Respondida"
                    : ""}
                </Caption>
                {latest.reason ? <Copy selectable>{latest.reason}</Copy> : null}
              </Group>
            ) : null}
            {access.edit || access.review || access.respond ? (
              <Row>
                {access.review && !review ? (
                  <Button label="Revisar reporte" icon="clipboard-check" onPress={() => visit("review")} />
                ) : null}
                {access.respond && !respond ? (
                  <Button label="Responder" icon="message-circle" onPress={() => visit("reply")} />
                ) : null}
                {access.edit ? (
                  <Button
                    label="Corregir reporte"
                    icon="pencil"
                    kind={access.review ? "secondary" : "primary"}
                    onPress={() => visit("edit")}
                  />
                ) : null}
                {review || respond ? (
                  <Button label="Cancelar" kind="quiet" onPress={() => visit("follow")} />
                ) : null}
              </Row>
            ) : null}
          </Panel>
          {source.error ? <Failure error={source.error} retry={source.reload} /> : null}
          <Split side={bodyWidth >= 1090 ? 340 : 295} aside={aside}>
            {review || respond ? (
              <Panel>
                <ReviewAction report={report} done={finish} reload={reload} respond={respond} />
              </Panel>
            ) : null}
            <Choices label="Reporte" value={active} onChange={visit} items={tabs} />
            {active === "follow" ? (
              <Panel>
                <History path={path} />
              </Panel>
            ) : null}
            {active === "photos" ? (
              <Panel>
                <Photos
                  path={path + "/attachments"}
                  upload={access.attachments}
                  canRemove={() => access.attachments}
                />
              </Panel>
            ) : null}
            {active === "responses" ? (
              <Panel>
                <Responses path={path} />
              </Panel>
            ) : null}
            {active === "messages" && report.status === "VALIDATED" ? (
              <Panel>
                <PublicMessages path={path} />
              </Panel>
            ) : null}
            {active === "reviews" && access.staff ? (
              <Panel>
                <Reviews path={path} />
              </Panel>
            ) : null}
            {active === "move" && access.staff && source.data ? (
              <Panel>
                <Duplicates
                  report={report}
                  source={source.data}
                  reload={reload}
                  done={(item) => {
                    inform("Reporte asociado a la incidencia #" + shortId(item.incidentId) + ".");
                    open("follow");
                    refresh();
                    router.replace(reportHref(item.reportId, "/review"));
                  }}
                />
              </Panel>
            ) : null}
          </Split>
        </>
      )}
    </Group>
  );
}
