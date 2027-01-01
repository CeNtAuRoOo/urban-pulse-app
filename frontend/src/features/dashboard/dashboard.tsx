import { useState } from "react";
import { View } from "react-native";
import { Restricted } from "@/components/access";
import { Data, Failure, ListData, Refresh } from "@/components/data";
import { Select, options } from "@/components/forms";
import { MapFrame } from "@/components/MapFrame";
import { Button, Caption, Dialog, Empty, Group, Heading, Loading, Panel, Title } from "@/components/ui";
import { layout as l, useSize } from "@/design/tokens";
import { IncidentRows } from "@/features/incidents/inbox";
import { PointDetails } from "@/features/territory/map";
import { initialViewport, normalizeViewport, province, type Focus, type Viewport } from "@/maps/types";
import { usePage, useResource, useViewState } from "@/services/hooks";
import { ApiError } from "@/services/http";
import { permissions } from "@/services/permissions";
import { useActor } from "@/services/session";
import type { Incident, MapFeature, MapResult } from "@/types/operations";
import type { Statistics } from "@/types/statistics";
import { Filters, blank } from "./filters";
import { Distribution, Overview } from "./indicators";

function useOperationalMap(filters: typeof blank) {
  const [focus, center] = useState<Focus>(province);
  const [viewport, view] = useState<Viewport>();
  const [selected, select] = useState("");
  const query = normalizeViewport(viewport ?? initialViewport);
  const map = useResource<MapResult>(viewport ? "/map/incidents" : null, {
    ...filters,
    scope: "operational",
    ...query,
  });
  const point = map.data?.items.find((item) => item.type === "INCIDENT" && item.incidentId === selected);
  const choose = (item: MapFeature) => {
    if (item.type === "CLUSTER") {
      select("");
      center({ ...item.coordinates, zoom: Math.min(22, query.zoom + 2) });
    } else select(item.incidentId);
  };
  return { map, focus, center, viewport, view, point, choose, select, zoom: query.zoom };
}

function Area({ area }: { area: ReturnType<typeof useOperationalMap> }) {
  const { map, point } = area;
  const { compact } = useSize();
  return (
    <Panel>
      <View style={l.spread}>
        <Heading>Mapa operativo</Heading>
        <Button
          label="Ver provincia"
          kind="quiet"
          icon="maximize"
          onPress={() => area.center({ ...province })}
        />
      </View>
      <Caption>El zoom y el área visible solo cambian el mapa. Selecciona un grupo para acercarte.</Caption>
      <MapFrame
        items={map.data?.items}
        focus={area.focus}
        onViewport={area.view}
        onSelect={area.choose}
        onError={() => area.view(initialViewport)}
        height={compact ? 310 : 370}
      />
      <Data resource={map} label="Consultando la zona…">
        {(result) => (
          <Caption>
            {result.totalIncidents.toLocaleString("es-ES")} en la zona · {result.count} marcadores o grupos ·
            Zoom {area.zoom}
          </Caption>
        )}
      </Data>
      {point?.type === "INCIDENT" ? (
        <Dialog visible title={point.category?.name ?? "Sin categoría"} onCancel={() => area.select("")}>
          <PointDetails point={point} from="/dashboard" />
        </Dialog>
      ) : null}
    </Panel>
  );
}

export function Dashboard() {
  const access = permissions(useActor());
  const scope = access.staff
    ? "Todos los expedientes municipales"
    : access.coordination.length
      ? "Departamentos que coordinas" + (access.technical.length ? " y trabajo asignado" : "")
      : "Trabajo asignado a ti o a tus equipos";
  return (
    <Restricted allowed={access.dashboard}>
      <Board scope={scope} />
    </Restricted>
  );
}

function Board({ scope }: { scope: string }) {
  const { bodyWidth } = useSize();
  const side = bodyWidth >= 970;
  const [filters, save] = useViewState("dashboard-filters", blank);
  const [sort, order] = useViewState("dashboard-sort", "");
  const stats = useResource<Statistics>("/analytics/statistics", filters);
  const area = useOperationalMap(filters);
  const list = usePage<Incident>(
    "/analytics/incidents",
    { ...filters, sort, pageSize: 10 },
    "dashboard-page"
  );
  const readings = [stats, area.map, list];
  const denied = readings.find((r) => r.error instanceof ApiError && [401, 403].includes(r.error.status));
  if (denied) return <Restricted allowed={false} />;
  return (
    <Group gap={18}>
      <Title
        description={scope}
        action={
          <Refresh
            refreshing={readings.some((r) => r.refreshing)}
            error={readings.find((r) => r.error instanceof ApiError && r.error.status === 429)?.error}
            reload={() => readings.forEach((r) => r.reload())}
          />
        }
      >
        Panel municipal
      </Title>
      <Filters
        value={filters}
        stats={stats.data}
        onApply={(next) => {
          area.select("");
          save(next);
          list.navigation.reset();
        }}
      />
      {stats.error ? (
        <Failure error={stats.error} retry={stats.reload} />
      ) : stats.data ? (
        <Overview stats={stats.data} />
      ) : (
        <Loading label="Calculando indicadores…" />
      )}
      <View style={{ flexDirection: side ? "row" : "column", gap: 18 }}>
        {stats.data ? (
          <Group style={side ? { flex: 4 } : null}>
            <Distribution stats={stats.data} />
          </Group>
        ) : null}
        <Group style={side ? { flex: 6 } : null}>
          <Area area={area} />
        </Group>
      </View>
      <View style={l.spread}>
        <Heading>Expedientes</Heading>
        <View style={{ width: 215, maxWidth: "100%" }}>
          <Select
            label="Orden"
            value={sort}
            placeholder="Más recientes"
            items={options({ "priority,desc": "Mayor prioridad", "priority,asc": "Menor prioridad" })}
            onChange={order}
          />
        </View>
      </View>
      <ListData<Incident>
        list={list}
        empty={
          <Panel>
            <Empty
              icon="inbox"
              title="Sin expedientes"
              hint="Comprueba los filtros y tu ámbito de trabajo."
            />
          </Panel>
        }
      >
        {(items) => <IncidentRows items={items} from="/dashboard" />}
      </ListData>
    </Group>
  );
}
