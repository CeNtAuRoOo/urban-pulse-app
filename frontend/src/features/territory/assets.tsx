import { useState } from "react";
import { View } from "react-native";
import { useAction, useCursorList, useResource } from "@/services/hooks";
import type { Asset, Coordinates } from "@/types/operations";
import { decimal } from "@/services/validation";
import { c, layout as l, useSize } from "@/design/tokens";
import {
  Button,
  Caption,
  Copy,
  Dialog,
  Empty,
  Group,
  Heading,
  Notice,
  Panel,
  Row,
  Title,
} from "@/components/ui";
import { Data, Feedback, ListData, Pager, Refresh } from "@/components/data";
import { Cell, Columns, Choices, Field, options } from "@/components/forms";
import { Column, Line, Lines } from "@/components/lines";
import { assetType, coordinateFields, coordinates, asText } from "./coordinates";
import { LocationFields } from "./location";

interface Search extends Pick<Coordinates, "latitude" | "longitude"> {
  type: string;
  radiusMeters: number;
}
const path = "/urban-assets";
export function Assets() {
  const [mode, setMode] = useState("catalog");
  const [type, setType] = useState("");
  const [filter, apply] = useState("");
  const [point, setPoint] = useState(coordinateFields);
  const [radius, setRadius] = useState("500");
  const [search, near] = useState<Search>();
  const action = useAction();
  const proximity = mode === "near";
  const list = useCursorList<Asset>(proximity ? null : path, { type: filter }, "context");
  const nearby = useResource<{ data: Asset[]; hasMore: boolean }>(
    proximity && search ? path : null,
    search ? { ...search } : undefined,
    "context"
  );
  const submit = () =>
    action.run(async () => {
      const source = assetType(type);
      if (proximity) {
        const params = {
          type: source,
          ...coordinates(point),
          radiusMeters: decimal(radius, 1, 5000, "un radio en metros"),
        };
        if (JSON.stringify(params) === JSON.stringify(search)) nearby.reload();
        near(params);
      } else {
        if (source === filter) list.reset();
        apply(source);
      }
    });
  return (
    <Group gap={20}>
      <Title description="Consulta el catálogo espacial o busca activos a una distancia concreta de un punto.">
        Activos urbanos
      </Title>
      <Choices
        label="Modo"
        value={mode}
        items={options({ catalog: "Catálogo", near: "Por proximidad" })}
        onChange={(value) => {
          setMode(value);
          action.clear();
        }}
      />
      <Panel>
        {proximity ? <LocationFields value={point} onChange={setPoint} accuracy={false} /> : null}
        <Columns>
          <Cell basis={260}>
            <Field
              label="Origen (opcional)"
              autoCapitalize="none"
              autoCorrect={false}
              placeholder="Nombre exacto del conjunto"
              limit={64}
              value={type}
              onChange={setType}
              onSubmitEditing={submit}
            />
          </Cell>
          {proximity ? (
            <Cell basis={180}>
              <Field
                label="Radio en metros"
                inputMode="decimal"
                value={radius}
                onChange={setRadius}
                hint="Entre 1 y 5.000 m"
                onSubmitEditing={submit}
              />
            </Cell>
          ) : null}
        </Columns>
        <Feedback action={action} />
        <Row>
          <Button
            label={proximity ? "Buscar cerca" : "Filtrar catálogo"}
            icon="search"
            onPress={submit}
            busy={action.busy}
          />
          <Button
            label="Limpiar"
            kind="quiet"
            onPress={() => {
              apply("");
              setType("");
              setPoint(coordinateFields());
              near(undefined);
              setRadius("500");
              action.clear();
            }}
          />
        </Row>
      </Panel>
      {proximity ? (
        search ? (
          <Group>
            <View style={l.spread}>
              <Heading>
                A {search.radiusMeters} m de {asText(search)}
              </Heading>
              <Refresh {...nearby} />
            </View>
            {search.type ? <Caption>Origen · {search.type}</Caption> : null}
            <Data resource={nearby}>
              {(result) => (
                <Group>
                  <Caption>Orden de proximidad, del más cercano al más lejano.</Caption>
                  {result.hasMore ? (
                    <Notice kind="warning">
                      Se muestran las primeras 500 coincidencias. Reduce el radio o elige un origen para
                      acotar la búsqueda.
                    </Notice>
                  ) : null}
                  <AssetRows key={JSON.stringify(search)} items={result.data} localPages />
                </Group>
              )}
            </Data>
          </Group>
        ) : null
      ) : (
        <Group>
          <View style={l.spread}>
            <Heading>{filter || "Todos los orígenes"}</Heading>
            <Refresh reload={list.reset} refreshing={list.refreshing} />
          </View>
          <ListData list={list} empty={<Missing />}>
            {(items) => <AssetRows items={items} />}
          </ListData>
        </Group>
      )}
    </Group>
  );
}
function Missing() {
  return (
    <Panel>
      <Empty
        icon="landmark"
        title="No hay activos en esta consulta"
        hint="Comprueba el origen de los datos o amplía la zona de búsqueda."
      />
    </Panel>
  );
}
function AssetRows({ items, localPages }: { items: Asset[]; localPages?: boolean }) {
  const [selected, open] = useState<Asset>();
  const detail = useResource<Asset>(selected ? path + "/" + selected.id : null, undefined, "context");
  const [page, go] = useState(0);
  const { bodyWidth } = useSize(),
    full = bodyWidth > 785;
  const pages = Math.ceil(items.length / 20);
  const offset = Math.min(page, Math.max(0, pages - 1));
  if (!items.length) return <Missing />;
  return (
    <Group gap={12}>
      <Lines
        header={
          full ? (
            <>
              <Column>Activo</Column>
              <Column>Categoría</Column>
              <Column>Origen</Column>
            </>
          ) : undefined
        }
      >
        {items.slice(offset * 20, offset * 20 + 20).map((item) => (
          <Line key={item.id} label={(item.name ?? "Activo") + " · " + item.id} onPress={() => open(item)}>
            <Column>
              <Copy variant="button" color={c.ink}>
                {item.name || "Activo sin nombre"}
              </Copy>
              <Caption>
                #{item.id}
                {!full ? " · " + item.sourceTable : ""}
              </Caption>
              {!full && item.category ? <Caption>{item.category}</Caption> : null}
            </Column>
            {full ? (
              <>
                <Column>
                  <Copy variant="small">{item.category || "—"}</Copy>
                </Column>
                <Column>
                  <Caption>{item.sourceTable}</Caption>
                </Column>
              </>
            ) : null}
          </Line>
        ))}
      </Lines>
      {localPages ? (
        <Pager
          nav={{
            pages,
            total: items.length,
            current: offset + 1,
            previous: offset ? () => go(offset - 1) : undefined,
            next: offset + 1 < pages ? () => go(offset + 1) : undefined,
            reset: () => go(0),
          }}
        />
      ) : null}
      <Dialog
        visible={!!selected}
        title={selected?.name || "Ficha del activo"}
        onCancel={() => open(undefined)}
      >
        {selected ? (
          <Data resource={detail}>
            {(asset) => (
              <Group>
                <Caption selectable>
                  #{asset.id} · {asset.sourceTable}
                </Caption>
                {asset.category ? <Copy selectable>{asset.category}</Copy> : null}
                {asset.description ? <Copy selectable>{asset.description}</Copy> : null}
                <Heading level={3}>Geometría WKT · EPSG:25830</Heading>
                <Copy selectable variant="small">
                  {asset.geom}
                </Copy>
              </Group>
            )}
          </Data>
        ) : null}
      </Dialog>
    </Group>
  );
}
