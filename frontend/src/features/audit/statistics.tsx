import { useState } from "react";
import { Pressable, View } from "react-native";
import { c, layout as l } from "@/design/tokens";
import type { Statistics } from "@/types/audit";
import { Button, Caption, Copy, Empty, Group, Panel, Row } from "@/components/ui";
import { Choices, options } from "@/components/forms";
import type { Filters } from "./filters";

const labels = { byDay: "Días", byAction: "Acciones", byResourceType: "Recursos" };
type Dimension = keyof typeof labels;
interface Props {
  data: Statistics;
  onFilter: (filter: Partial<Filters>) => void;
}
const number = new Intl.NumberFormat("es-ES", { useGrouping: true });
export function Breakdown({ data, onFilter }: Props) {
  const [dimension, choose] = useState<Dimension>("byDay");
  const [more, expand] = useState(false);
  const rows = [...data[dimension]].sort((a, b) =>
    dimension === "byDay" ? b.key.localeCompare(a.key) : b.count - a.count
  );
  const largest = Math.max(1, ...rows.map((row) => row.count));
  return (
    <Panel>
      <Group gap={5}>
        <Caption>Eventos recibidos</Caption>
        <Copy variant="display" color={c.ink} style={l.numeric}>
          {number.format(data.totalEvents)}
        </Copy>
        <Caption>
          Del {data.fromDate.slice(0, 10)} al {data.toDate.slice(0, 10)} · UTC
        </Caption>
      </Group>
      <Choices
        label="Agrupar por"
        value={dimension}
        onChange={(value) => {
          choose(value as Dimension);
          expand(false);
        }}
        items={options(labels)}
      />
      {!rows.length ? (
        <Empty icon="chart-column" title="No se han recibido eventos en este intervalo" />
      ) : (
        <Group gap={5}>
          <Caption>
            Selecciona una fila para filtrar los eventos.
            {dimension === "byDay" ? " Solo aparecen días con actividad." : ""}
          </Caption>
          {(more ? rows : rows.slice(0, 8)).map((row) => (
            <Pressable
              role="button"
              key={row.key}
              accessibilityHint="Filtrar eventos"
              accessibilityLabel={
                process.env.EXPO_OS === "web"
                  ? undefined
                  : row.key + " " + number.format(row.count) + " eventos. Filtrar"
              }
              style={({ pressed }) => ({
                gap: 6,
                minHeight: 46,
                justifyContent: "center",
                paddingVertical: 6,
                backgroundColor: pressed ? c.blueWash : c.transparent,
              })}
              onPress={() =>
                onFilter(
                  dimension === "byDay"
                    ? { fromDate: row.key, toDate: row.key, startTime: "", endTime: "" }
                    : dimension === "byAction"
                      ? { action: row.key }
                      : { resourceType: row.key }
                )
              }
            >
              <View style={[l.spread, { flexWrap: "nowrap" }]}>
                <Copy variant="small" color={c.ink}>
                  {row.key}
                </Copy>
                <Copy variant="label" style={l.numeric}>
                  {number.format(row.count)}
                </Copy>
              </View>
              <View style={{ backgroundColor: c.line, height: 7, borderRadius: 4 }}>
                <View
                  style={{
                    width: ((100 * row.count) / largest + "%") as `${number}%`,
                    minWidth: row.count ? 2 : 0,
                    height: 7,
                    borderRadius: 4,
                    backgroundColor: dimension === "byDay" ? c.blue : c.teal,
                  }}
                />
              </View>
            </Pressable>
          ))}
          {rows.length > 8 ? (
            <Row>
              <Button
                kind="quiet"
                label={more ? "Mostrar menos" : "Ver los " + rows.length + " grupos"}
                expanded={more}
                onPress={() => expand(!more)}
              />
            </Row>
          ) : null}
        </Group>
      )}
    </Panel>
  );
}
