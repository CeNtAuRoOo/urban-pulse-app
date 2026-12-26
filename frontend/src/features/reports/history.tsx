import { View } from "react-native";
import { useCursorList } from "@/services/hooks";
import { decisions, priorities, reportLabels } from "@/services/format";
import type { HistoryEvent } from "@/types/audit";
import type { InformationResponse, Notice as PublicNotice, Review } from "@/types/operations";
import { layout as l } from "@/design/tokens";
import { Badge, Caption, Copy, Empty, Group, Heading, type IconName } from "@/components/ui";
import { ListData, Refresh } from "@/components/data";
import { Archive, Moment } from "@/components/timeline";

const icons: Record<HistoryEvent["eventType"], IconName> = {
  CREATED: "file-plus",
  UPDATED: "pencil",
  REVIEWED: "clipboard-check",
  INFORMATION_RESPONDED: "message-circle",
  DEPARTMENT_REFERRED: "building-2",
  DEPARTMENT_TRANSFERRED: "arrow-right-left",
  WORK_ASSIGNED: "hard-hat",
  IN_PROGRESS: "wrench",
  ASSIGNED_TO_DEPARTMENT: "building-2",
  RESOLVED: "circle-check",
  REOPENED: "rotate-ccw",
  CLOSED: "archive",
  PRIORITY_CHANGED: "flag",
};
export function History({ path }: { path: string }) {
  const list = useCursorList<HistoryEvent>(path + "/history", {}, "audit");
  return (
    <Group>
      <View style={l.spread}>
        <Heading>Historial del reporte</Heading>
        <Refresh reload={list.reset} refreshing={list.refreshing} />
      </View>
      <Caption>
        Los cambios recientes pueden tardar en aparecer. Actualizar vuelve al principio del historial.
      </Caption>
      <ListData
        list={list}
        empty={
          <Empty
            title="Aún no hay eventos"
            icon="history"
            hint="El seguimiento se actualiza al recibir los cambios del servicio municipal."
          />
        }
      >
        {(items) => (
          <View>
            {items.map((event) => (
              <Moment
                key={event.id}
                title={event.summary}
                date={event.occurredAt}
                icon={icons[event.eventType]}
              >
                {event.actor ? <Caption>{event.actor.displayName}</Caption> : null}
                {event.details.decision ? (
                  <Copy variant="label">{decisions[event.details.decision]}</Copy>
                ) : null}
                {event.details.reason ? <Copy selectable>{event.details.reason}</Copy> : null}
                {event.details.departmentName ? <Copy>{event.details.departmentName}</Copy> : null}
                {event.details.priority ? (
                  <Copy>Prioridad {priorities[event.details.priority].toLocaleLowerCase("es")}</Copy>
                ) : null}
              </Moment>
            ))}
          </View>
        )}
      </ListData>
    </Group>
  );
}
export function Responses({ path }: { path: string }) {
  return (
    <Archive<InformationResponse>
      title="Respuestas a solicitudes"
      empty="Aún no hay respuestas"
      path={path + "/information-responses"}
      icon="message-circle"
      summary={(item) => ({
        title: item.respondedBy?.displayName ?? "Respuesta del informante",
        date: item.respondedAt,
        content: <Copy selectable>{item.message}</Copy>,
      })}
      detail={(item) => (
        <>
          <Copy selectable>{item.message}</Copy>
          <Caption selectable>Solicitud · {item.reviewId}</Caption>
        </>
      )}
    />
  );
}
export function Reviews({ path }: { path: string }) {
  return (
    <Archive<Review>
      title="Revisiones internas"
      empty="Todavía no se ha revisado"
      path={path + "/reviews"}
      icon="clipboard-check"
      summary={(item) => ({
        title: decisions[item.decision],
        date: item.reviewedAt,
        content: (
          <>
            <Caption>{item.reviewedBy.displayName}</Caption>
            {item.reason ? <Copy selectable>{item.reason}</Copy> : null}
          </>
        ),
      })}
      detail={(item) => (
        <>
          <Copy>{item.reviewedBy.displayName}</Copy>
          {item.reason ? <Copy selectable>{item.reason}</Copy> : null}
          <View style={l.row}>
            <Badge>{reportLabels[item.resultingStatus]}</Badge>
          </View>
        </>
      )}
    />
  );
}
export function PublicMessages({ path }: { path: string }) {
  const list = useCursorList<PublicNotice>(path + "/comments");
  return (
    <Group>
      <View style={l.spread}>
        <Heading>Comunicados públicos</Heading>
        <Refresh reload={list.reset} refreshing={list.refreshing} />
      </View>
      <Caption>Mensajes publicados desde la asociación del reporte a la incidencia actual.</Caption>
      <ListData list={list} empty={<Empty icon="messages-square" title="Todavía no hay comunicados" />}>
        {(rows) => (
          <View>
            {rows.map((row) => (
              <Moment key={row.id} title="Ayuntamiento" date={row.createdAt} icon="megaphone">
                <Copy selectable>{row.body}</Copy>
              </Moment>
            ))}
          </View>
        )}
      </ListData>
    </Group>
  );
}
