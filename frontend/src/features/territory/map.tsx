import { useState } from "react";
import { View } from "react-native";
import { useResource, useViewState } from "@/services/hooks";
import type { MapFeature, MapPoint, MapResult } from "@/types/operations";
import { incidentHref } from "@/services/navigation";
import { statusLabels, day, shortId } from "@/services/format";
import {
  initialViewport,
  mapKey,
  normalizeViewport,
  province,
  type Focus,
  type Viewport,
} from "@/maps/types";
import { c, layout as l, useSize } from "@/design/tokens";
import {
  Badge,
  Button,
  Caption,
  Copy,
  Dialog,
  Empty,
  Group,
  Heading,
  Nav,
  Panel,
  Row,
  Title,
} from "@/components/ui";
import { Column, Line, Lines } from "@/components/lines";
import { IncidentBadge, PriorityMark } from "@/components/status";
import { Data, Pager, Refresh } from "@/components/data";
import { Cell, Columns, Select, options } from "@/components/forms";
import { CatalogSelect } from "@/components/select-resource";
import { MapFrame } from "@/components/MapFrame";
import { asText } from "./coordinates";
import { Locate } from "./location";

function Precision({ point }: { point: MapPoint }) {
  return point.coordinatePrecision === "EXACT" ? (
    <Badge kind="success" icon="circle">
      Exacta
    </Badge>
  ) : (
    <Badge kind="special" icon="diamond">
      Aproximada
    </Badge>
  );
}
export function PointDetails({ point, from = "/map" }: { point: MapPoint; from?: string }) {
  return (
    <>
      <View style={{ alignSelf: "flex-start" }}>
        <Precision point={point} />
      </View>
      <Copy selectable>{point.title}</Copy>
      <Row>
        <IncidentBadge status={point.status} />
        <PriorityMark priority={point.priority} />
      </Row>
      <Caption selectable>
        {asText(point.coordinates)} · {day(point.createdAt)}
      </Caption>
      {point.canAccessPrivateDetail ? (
        <Nav
          label="Abrir incidencia"
          kind="primary"
          end="arrow-right"
          href={incidentHref(point.incidentId, from)}
        />
      ) : (
        <Caption>La consulta en el mapa no concede acceso al expediente privado.</Caption>
      )}
    </>
  );
}
function Results({
  items,
  select,
  selected,
}: {
  items: MapFeature[];
  select: (feature: MapFeature) => void;
  selected?: string;
}) {
  const [offset, set] = useState(0);
  const pages = Math.ceil(items.length / 10);
  const pos = Math.max(0, Math.min(pages - 1, offset));
  if (!items.length)
    return (
      <Panel>
        <Empty icon="map-pin" title="Sin incidencias visibles" hint="Amplía el área o cambia los filtros." />
      </Panel>
    );
  return (
    <Group gap={10}>
      <Lines>
        {items.slice(pos * 10, pos * 10 + 10).map((item) => {
          const cluster = item.type === "CLUSTER";
          const title = cluster
            ? item.incidentCount + " incidencias"
            : (item.category?.name ?? "Sin categoría");
          const info = cluster
            ? "Acercar al grupo"
            : statusLabels[item.status] + " · #" + shortId(item.incidentId);
          return (
            <Line
              key={mapKey(item)}
              label={title + " · " + info}
              selected={selected === mapKey(item)}
              onPress={() => select(item)}
            >
              <Column>
                <Copy variant="label">{title}</Copy>
                <Caption>{info}</Caption>
                {!cluster ? <Precision point={item} /> : <Caption>{asText(item.coordinates)}</Caption>}
              </Column>
            </Line>
          );
        })}
      </Lines>
      <Pager
        nav={{
          pages,
          total: items.length,
          current: pos + 1,
          previous: pos ? () => set(pos - 1) : undefined,
          next: pos + 1 < pages ? () => set(pos + 1) : undefined,
          reset: () => set(0),
        }}
      />
    </Group>
  );
}
const initial = { status: "", categoryId: "", viewport: initialViewport };
export function IncidentMap() {
  const { bodyWidth, compact, height } = useSize(),
    side = bodyWidth > 945;
  const [state, save] = useViewState("territory", initial);
  const { status, categoryId, viewport } = state;
  const [focus, center] = useState<Focus>(() =>
    viewport === initialViewport
      ? province
      : {
          latitude: (viewport.minLat + viewport.maxLat) / 2,
          longitude: (viewport.minLon + viewport.maxLon) / 2,
          zoom: viewport.zoom,
        }
  );
  const [ready, setReady] = useState(false);
  const query = normalizeViewport(viewport);
  const result = useResource<MapResult>(ready ? "/map/incidents" : null, { ...query, status, categoryId });
  const [key, mark] = useState("");
  const [filters, toggle] = useState(false);
  const selected = result.data?.items.find((i) => i.type === "INCIDENT" && i.incidentId === key);
  function select(item: MapFeature) {
    if (item.type === "CLUSTER") {
      mark("");
      center({ ...item.coordinates, zoom: Math.min(22, viewport.zoom + 2) });
    } else mark(item.incidentId);
  }
  function view(next: Viewport) {
    setReady(true);
    if (JSON.stringify(next) !== JSON.stringify(viewport)) save({ ...state, viewport: next });
  }
  return (
    <Group gap={18}>
      <Title
        description={compact ? undefined : "Explora las incidencias visibles en la provincia de Málaga."}
        action={compact ? undefined : <Refresh {...result} />}
      >
        Mapa de incidencias
      </Title>
      {compact ? (
        <View style={l.spread}>
          <Button
            kind="secondary"
            label={status || categoryId ? "Filtros activos" : "Filtros"}
            expanded={filters}
            icon="sliders-horizontal"
            onPress={() => toggle(!filters)}
          />
          <Row>
            <Button
              label="Ver provincia"
              icon="maximize"
              onlyIcon
              kind="secondary"
              onPress={() => {
                mark("");
                center({ ...province });
              }}
            />
            <Refresh {...result} onlyIcon />
          </Row>
        </View>
      ) : null}
      {!compact || filters ? (
        <Columns>
          <Cell>
            <Select
              label="Estado"
              placeholder="Todos"
              items={options(statusLabels)}
              value={status}
              onChange={(status) => {
                mark("");
                save({ ...state, status });
              }}
            />
          </Cell>
          <Cell>
            <CatalogSelect
              kind="categories"
              all
              value={categoryId}
              onChange={(categoryId) => {
                mark("");
                save({ ...state, categoryId });
              }}
            />
          </Cell>
          {!compact ? (
            <View style={{ alignSelf: "flex-end" }}>
              <Button
                label="Ver provincia"
                kind="secondary"
                icon="maximize"
                onPress={() => {
                  mark("");
                  center({ ...province });
                }}
              />
            </View>
          ) : null}
          <View style={{ alignSelf: "flex-end", flexShrink: 1 }}>
            <Locate onPosition={(point) => center({ ...point, zoom: 16 })} />
          </View>
        </Columns>
      ) : null}
      <View
        style={{
          gap: 20,
          flexDirection: side ? "row" : "column",
          alignItems: side ? "flex-start" : "stretch",
        }}
      >
        <Group style={side ? l.fill : null} gap={12}>
          {compact && !filters ? (
            <View style={l.spread}>
              <Locate onPosition={(point) => center({ ...point, zoom: 16 })} />
              {result.data ? (
                <Caption>{result.data.totalIncidents.toLocaleString("es-ES")} en la zona</Caption>
              ) : null}
            </View>
          ) : null}
          <MapFrame
            items={result.data?.items}
            highlighted={key}
            onError={() => setReady(true)}
            onViewport={view}
            onSelect={select}
            focus={focus}
            height={
              compact
                ? Math.max(300, Math.min(420, height * 0.45))
                : Math.max(410, Math.min(690, height * 0.6))
            }
          />
          <Row>
            <Badge kind="info">Grupo</Badge>
            <Badge kind="success" icon="circle">
              Exacta
            </Badge>
            <Badge kind="special" icon="diamond">
              Aproximada
            </Badge>
          </Row>
          <Caption>
            Las ubicaciones aproximadas se agrupan en celdas de unos 100 m. Puede haber puntos superpuestos.
            Para consultar cada uno, utiliza la lista.
          </Caption>
        </Group>
        <Group style={side ? { width: 326 } : null} gap={12}>
          {selected?.type === "INCIDENT" ? (
            side ? (
              <Panel style={{ borderColor: c.blueLine }}>
                <View style={l.spread}>
                  <Heading style={l.fill}>{selected.category?.name ?? "Sin categoría"}</Heading>
                  <Button label="Cerrar selección" onlyIcon icon="x" kind="quiet" onPress={() => mark("")} />
                </View>
                <PointDetails point={selected} />
              </Panel>
            ) : (
              <Dialog visible title={selected.category?.name ?? "Sin categoría"} onCancel={() => mark("")}>
                <PointDetails point={selected} />
              </Dialog>
            )
          ) : null}
          <Data resource={{ ...result, loading: !ready || result.loading }} label="Consultando la zona…">
            {(map) => (
              <Group gap={12}>
                <Heading>
                  {map.totalIncidents.toLocaleString("es-ES")}{" "}
                  {map.totalIncidents === 1 ? "incidencia" : "incidencias"}
                </Heading>
                <Caption>
                  {map.count} {map.count === 1 ? "marcador" : "marcadores"} en el área visible · Zoom de
                  consulta {query.zoom}
                </Caption>
                <Results key={JSON.stringify(state)} items={map.items} select={select} selected={key} />
              </Group>
            )}
          </Data>
        </Group>
      </View>
    </Group>
  );
}
