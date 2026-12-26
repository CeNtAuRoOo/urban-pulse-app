import { useState } from "react";
import { View } from "react-native";
import { useQuery } from "@tanstack/react-query";
import { type Href, useLocalSearchParams, useRouter } from "expo-router";
import { useActor, useSession } from "@/services/session";
import { useDetail, usePage, useResource } from "@/services/hooks";
import { useFormNavigation } from "@/services/form-guard";
import { returnTarget } from "@/services/navigation";
import { permissions } from "@/services/permissions";
import { when, shortId, reportLabels } from "@/services/format";
import type { Team } from "@/types/api";
import type { Incident, ReportSummary, Assignment } from "@/types/operations";
import { c, layout as l, useSize } from "@/design/tokens";
import { ResourceRoute } from "@/components/access";
import {
  Back,
  Badge,
  Button,
  Caption,
  Copy,
  Empty,
  Group,
  Heading,
  Loading,
  Nav,
  Notice,
  Panel,
  Row,
  Split,
  Title,
  type IconName,
} from "@/components/ui";
import { Data, DetailData, Failure, ListData, Refresh } from "@/components/data";
import { Choices, options, Select } from "@/components/forms";
import { IncidentBadge, PriorityMark } from "@/components/status";
import { useScrollToTop } from "@/components/ScreenScroll";
import { Photos } from "@/components/Photos";
import { PointLocation } from "../territory/location";
import { ReportRows } from "../reports/rows";
import { actionsFor, checkCase, scopeFor, type Checks, type Task } from "./case-access";
import { CaseEditor, success, taskName } from "./action";
import { AssignmentHistory, Comments, PriorityHistory, ReferralHistory, StateHistory } from "./history";

const icons: Record<Task, IconName> = {
  assign: "user-plus",
  replace: "replace",
  withdraw: "undo-2",
  accept: "check",
  start: "play",
  resolve: "circle-check",
  priority: "flag",
  refer: "send",
  transfer: "arrow-right-left",
  reopen: "rotate-ccw",
  close: "archive",
};
export function IncidentDetails() {
  return <ResourceRoute>{(id) => <Detail id={id} />}</ResourceRoute>;
}
function Detail({ id }: { id: string }) {
  const access = permissions(useActor());
  const { from } = useLocalSearchParams();
  const target = returnTarget(
    from,
    access.staff
      ? "/incidents"
      : access.coordination.length
        ? "/departmental"
        : access.technical.length
          ? "/assigned"
          : "/map"
  );
  const path = "/incidents/" + id;
  const item = useDetail<Incident>(path);
  const guard = useFormNavigation();
  const top = useScrollToTop();
  const [message, tell] = useState("");
  const refresh = (text = "") => {
    top();
    tell(text);
    void item.reset();
  };
  return (
    <Group gap={16}>
      <View style={l.spread}>
        <Back {...target} />
        <Refresh reload={() => guard.request(() => refresh())} refreshing={item.refreshing} />
      </View>
      {message ? <Notice kind="success">{message}</Notice> : null}
      <DetailData resource={item} title="Detalle de incidencia">
        {({ data }) => (
          <Body path={path} item={data} reload={item.recheck} refreshing={item.refreshing} finish={refresh} />
        )}
      </DetailData>
    </Group>
  );
}

function Body({
  path,
  item,
  reload,
  refreshing,
  finish,
}: {
  path: string;
  item: Incident;
  reload: () => Promise<boolean>;
  refreshing: boolean;
  finish: (message: string) => void;
}) {
  const user = useActor();
  const { api, epoch, inform } = useSession();
  const scope = scopeFor(user, item);
  const { bodyWidth } = useSize();
  const router = useRouter();
  const guard = useFormNavigation();
  const [tab, open] = useState("reports");
  const [task, edit] = useState<Task>();
  const check = useQuery({
    queryKey: [epoch, "case", item.incidentId, item.version],
    queryFn: ({ signal }) => checkCase(api, user, item, signal),
  });
  const checks = check.isError ? undefined : check.data;
  const actions = actionsFor(user, item, checks);
  const active = item.currentAssignment;
  const busy = refreshing || check.isFetching;
  const done = (next: Task) => {
    if (next === "resolve" && !scope.history) {
      inform(success.resolve, "/assigned");
      router.replace("/assigned");
      return;
    }
    finish(success[next]);
  };
  const roles = {
    reports: "Reportes",
    comments: "Comentarios",
    ...(active ? { photos: "Fotos del trabajo" } : {}),
    assignments: "Asignaciones",
    changes: "Estados",
    ...(scope.history ? { priority: "Prioridad" } : {}),
    ...(scope.global ? { referrals: "Derivaciones" } : {}),
  };
  const page = Object.hasOwn(roles, tab) ? tab : "reports";
  const visit = (next: string) => {
    if (page !== next)
      guard.request(() => {
        edit(undefined);
        open(next);
      });
  };
  const title = item.category?.name ?? "Incidencia sin clasificar";
  const notes = (
    <Panel>
      <Heading>Expediente</Heading>
      <Group gap={4}>
        <Caption>Departamento responsable</Caption>
        <Copy variant="label">{item.assignedDepartment?.name ?? "Sin derivar"}</Copy>
      </Group>
      <Group gap={5}>
        <Caption>Reportes validados</Caption>
        <Copy variant="label">
          {item.validatedReportCount}
          {item.reportCount !== undefined ? " de " + item.reportCount : ""}
        </Copy>
      </Group>
      <View style={l.rule} />
      <PointLocation point={item.location.coordinates} label="Punto de la incidencia" />
      <View style={l.rule} />
      <Group gap={7}>
        <Caption>Alta · {when(item.createdAt)}</Caption>
        <Caption>Actualización · {when(item.updatedAt)}</Caption>
        {item.resolvedAt ? <Caption>Resolución · {when(item.resolvedAt)}</Caption> : null}
        {item.closedAt ? <Caption>Cierre · {when(item.closedAt)}</Caption> : null}
        <Caption selectable>ID de incidencia · {item.incidentId}</Caption>
        <Caption>Versión · {item.version}</Caption>
      </Group>
    </Panel>
  );
  return (
    <Group gap={18}>
      <Row style={{ gap: 14 }}>
        <IncidentBadge status={item.status} />
        <PriorityMark priority={item.priority} />
        <Caption>Incidencia #{shortId(item.incidentId)}</Caption>
      </Row>
      <Title description={item.assignedDepartment?.name}>{title}</Title>
      <Split side={bodyWidth >= 1080 ? 320 : 290} aside={notes}>
        {item.status !== "CLOSED" || task ? (
          <Panel>
            {active ? <Current item={item} path={path} history={scope.history} /> : null}
            {check.error ? <Failure error={check.error} retry={() => void check.refetch()} /> : null}
            {task ? (
              <CaseEditor
                task={task}
                item={item}
                refreshing={busy}
                allowed={actions.available.includes(task)}
                done={done}
                cancel={() => edit(undefined)}
                refresh={async () => {
                  const [current, eligibility] = await Promise.all([reload(), check.refetch()]);
                  return current && eligibility.isSuccess;
                }}
              />
            ) : check.isPending ? (
              <Loading label="Comprobando el ámbito de trabajo…" />
            ) : (
              <>
                {checks ? <Guidance item={item} checks={checks} /> : null}
                {actions.available.length ? (
                  <Row>
                    {actions.available.map((next, index) => (
                      <Button
                        key={next}
                        icon={icons[next]}
                        label={taskName(item, next)}
                        kind={index ? "secondary" : "primary"}
                        disabled={busy}
                        onPress={() =>
                          guard.request(() => {
                            edit(next);
                            open("reports");
                          })
                        }
                      />
                    ))}
                  </Row>
                ) : null}
              </>
            )}
          </Panel>
        ) : null}
        <Group gap={14}>
          <Choices label="Incidencia" value={page} items={options(roles)} onChange={visit} />
          {page === "reports" ? (
            <Reports path={path} global={scope.global} />
          ) : (
            <Panel>
              {page === "priority" && scope.history ? <PriorityHistory path={path} /> : null}
              {page === "referrals" && scope.global ? <ReferralHistory path={path} /> : null}
              {page === "assignments" ? (
                <AssignmentHistory path={path} current={active?.id} showActive={() => visit("photos")} />
              ) : null}
              {page === "changes" ? <StateHistory path={path} /> : null}
              {page === "comments" ? (
                <Comments path={path} closed={item.status === "CLOSED"} canPublish={actions.publicComment} />
              ) : null}
              {page === "photos" && active ? (
                <Group>
                  {!active.accepted ? (
                    <Caption>La aportación de fotos se habilita al aceptar el trabajo.</Caption>
                  ) : null}
                  <Photos
                    path={path + "/assignments/" + active.id + "/attachments"}
                    key={active.id}
                    upload={actions.upload}
                    canRemove={(photo) =>
                      actions.moderate || (actions.upload && photo.uploadedBy === user.id)
                    }
                    title="Fotos del trabajo activo"
                  />
                </Group>
              ) : null}
            </Panel>
          )}
        </Group>
      </Split>
    </Group>
  );
}

function Guidance({ item, checks }: { item: Incident; checks: Checks }) {
  const actor = useActor();
  const { supervisor } = scopeFor(actor, item);
  if (checks.interested && !checks.executes)
    return (
      <Notice kind="warning">
        Tienes un reporte propio sin rechazar en esta incidencia. No puedes tomar decisiones municipales ni
        publicar comunicados.
      </Notice>
    );
  if (item.status === "PENDING") {
    if (!item.validatedReportCount)
      return <Copy>Revisa los reportes. La prioridad se puede fijar después de validar al menos uno.</Copy>;
    if (checks.pendingReviews)
      return <Copy>Quedan reportes pendientes. Completa la revisión antes de derivar la incidencia.</Copy>;
    return (
      <Copy>
        {item.priority
          ? "Revisión completa. Puedes derivar la incidencia a un departamento."
          : "Revisión completa. Fija una prioridad antes de derivar la incidencia."}
      </Copy>
    );
  }
  if (item.status === "RESOLVED")
    return (
      <Group gap={8}>
        <Copy>Trabajo resuelto. Consulta las notas en el historial de estados.</Copy>
        {supervisor && checks.lastResolver === actor.id ? (
          <Caption>Otra persona debe supervisar el cierre porque tú resolviste la incidencia.</Caption>
        ) : null}
        {checks.pendingReviews ? (
          <Caption>El cierre requiere terminar las revisiones pendientes.</Caption>
        ) : null}
      </Group>
    );
  if (item.status === "ASSIGNED_TO_DEPARTMENT")
    return (
      <Copy>
        {checks.distributed
          ? "Trabajo en cola. El historial de asignaciones impide cambiar la prioridad o el departamento."
          : "La incidencia está en la cola del departamento."}
      </Copy>
    );
  if (!checks.executes) return null;
  return (
    <Caption>
      {item.status === "IN_PROGRESS"
        ? "Documenta el trabajo antes de resolver la incidencia."
        : item.currentAssignment?.accepted
          ? "El trabajo está aceptado. Puedes iniciar la intervención."
          : "Acepta la asignación para poder iniciar el trabajo."}
    </Caption>
  );
}
function Current({ item, path, history }: { item: Incident; path: string; history: boolean }) {
  const job = item.currentAssignment!;
  const detail = useResource<Assignment>(path + "/assignments/" + job.id);
  const teamPath =
    history && item.assignedDepartment && job.teamId
      ? "/departments/" + item.assignedDepartment.id + "/teams/" + job.teamId
      : null;
  const team = useResource<Team>(teamPath);
  return (
    <Group gap={9}>
      <View style={l.spread}>
        <Heading>{job.teamId ? (team.data?.name ?? "Trabajo en equipo") : "Trabajo individual"}</Heading>
        <Badge kind={job.accepted ? "success" : "warning"}>{job.accepted ? "Aceptado" : "Por aceptar"}</Badge>
      </View>
      <Caption>
        Asignación #{shortId(job.id)} · {when(job.assignedAt)}
      </Caption>
      <Data resource={detail}>
        {(assignment) => (
          <Copy color={c.ink} selectable>
            {assignment.reason}
          </Copy>
        )}
      </Data>
      {job.acceptedAt ? <Caption>Aceptación · {when(job.acceptedAt)}</Caption> : null}
      {teamPath ? (
        <Row>
          <Nav kind="quiet" href={teamPath as Href} label="Ver equipo" end="arrow-up-right" />
        </Row>
      ) : null}
      {team.error ? <Failure error={team.error} retry={team.reload} /> : null}
    </Group>
  );
}
function Reports({ path, global }: { path: string; global: boolean }) {
  const [status, set] = useState("");
  const list = usePage<ReportSummary>(path + "/reports", { status: global ? status : undefined });
  return (
    <Group gap={12}>
      <View style={l.spread}>
        <Heading>{global ? "Reportes asociados" : "Reportes validados"}</Heading>
        <Refresh {...list} />
      </View>
      {global ? (
        <Select
          label="Estado de revisión"
          placeholder="Todos"
          value={status}
          items={options(reportLabels)}
          onChange={set}
        />
      ) : null}
      <ListData
        list={list}
        empty={
          <Panel>
            <Empty title="Sin reportes en esta selección" />
          </Panel>
        }
      >
        {(items) => <ReportRows items={items} from={path} />}
      </ListData>
    </Group>
  );
}
