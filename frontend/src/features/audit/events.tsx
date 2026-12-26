import { type Href } from "expo-router";
import { View } from "react-native";
import { useResource } from "@/services/hooks";
import { permissions } from "@/services/permissions";
import { useActor } from "@/services/session";
import { auditWhen, shortId } from "@/services/format";
import type { AuditEvent } from "@/types/audit";
import { c, layout as l, useSize } from "@/design/tokens";
import {
  Back,
  Badge,
  Caption,
  Copy,
  Disclosure,
  Empty,
  Group,
  Heading,
  Panel,
  Row,
  Title,
} from "@/components/ui";
import { Column, Line, Lines } from "@/components/lines";
import { Data, Refresh } from "@/components/data";
import { ResourceRoute, Restricted } from "@/components/access";

export function AuditRows({ rows }: { rows: AuditEvent[] }) {
  const { compact } = useSize();
  return (
    <Lines>
      {rows.map((event) => (
        <Line
          key={event.id}
          label={event.action + " · " + shortId(event.id)}
          href={("/audit/" + event.id) as Href}
        >
          <Column>
            <Row>
              <Badge kind="info">{event.resourceType}</Badge>
              {compact ? (
                <Caption>
                  {auditWhen(event.occurredAt)} · #{shortId(event.id)}
                </Caption>
              ) : null}
            </Row>
            <Copy variant="label" color={c.ink}>
              {event.action}
            </Copy>
            <Caption numberOfLines={2}>{event.summary || event.resourceId}</Caption>
          </Column>
          {compact ? null : (
            <Column width={158}>
              <Copy variant="small">{auditWhen(event.occurredAt)}</Copy>
              <Caption>#{shortId(event.id)}</Caption>
            </Column>
          )}
        </Line>
      ))}
    </Lines>
  );
}
function Identifier({ label, value }: { label: string; value?: string | null }) {
  if (!value) return null;
  return (
    <Group gap={3}>
      <Caption>{label}</Caption>
      <Copy selectable variant="label">
        {value}
      </Copy>
    </Group>
  );
}
export function AuditDetail() {
  return (
    <Restricted allowed={permissions(useActor()).audit}>
      <ResourceRoute>{(id) => <Event id={id} />}</ResourceRoute>
    </Restricted>
  );
}
function Event({ id }: { id: string }) {
  const item = useResource<AuditEvent>("/audit-events/" + id, undefined, "audit");
  return (
    <Group gap={18} style={{ maxWidth: 1000 }}>
      <View style={l.spread}>
        <Back label="Auditoría" href="/audit" />
        <Refresh {...item} />
      </View>
      <Title>Detalle de evento</Title>
      <Data resource={item}>
        {(data) => (
          <Panel>
            <Row>
              <Badge kind="info">{data.resourceType}</Badge>
              <Badge>Esquema v{data.schemaVersion}</Badge>
            </Row>
            <Heading selectable>{data.action}</Heading>
            {data.summary ? <Copy selectable>{data.summary}</Copy> : null}
            <View style={l.rule} />
            <Identifier label="ID de evento" value={data.id} />
            <Identifier label="Origen" value={data.source} />
            <Identifier label="Fecha del hecho (UTC)" value={data.occurredAt} />
            <Identifier label="Recepción (UTC)" value={data.receivedAt} />
            <Identifier label="Actor" value={data.actorUserId} />
            <Identifier label="Recurso" value={data.resourceId} />
            <Identifier label="Reporte" value={data.reportId} />
            <Identifier label="Incidencia" value={data.incidentId} />
            <Identifier label="Petición" value={data.requestId} />
            <View style={l.rule} />
            <Disclosure title="Datos del evento" initial icon="list">
              {Object.keys(data.details).length ? (
                Object.entries(data.details).map(([field, value]) => (
                  <Identifier key={field} label={field} value={value} />
                ))
              ) : (
                <Empty title="Sin datos adicionales" />
              )}
            </Disclosure>
          </Panel>
        )}
      </Data>
    </Group>
  );
}
