import { useState } from "react";
import { View } from "react-native";
import { Button, Caption, Copy, Group, Heading, Panel, Row } from "@/components/ui";
import { Choices, options } from "@/components/forms";
import { c, layout as l, useSize } from "@/design/tokens";
import { priorities, statusLabels, when } from "@/services/format";
import type { Bucket, Statistics } from "@/types/statistics";

const numbers = new Intl.NumberFormat("es-ES", { maximumFractionDigits: 2 });
const format = (n: number) => numbers.format(n);
const labels: Record<string, string> = { ...statusLabels, ...priorities };
const dimensions = {
  byStatus: "Estado",
  byCategory: "Categoría",
  byPriority: "Prioridad",
  byDepartment: "Departamento",
};

function label(item: Bucket, dimension: keyof typeof dimensions) {
  if (item.other) return "Resto";
  if (!item.key) {
    if (dimension === "byCategory") return "Sin categoría";
    if (dimension === "byDepartment") return "Sin departamento";
    return "Sin clasificar";
  }
  return item.name ?? labels[item.key] ?? item.key;
}

export function Overview({ stats }: { stats: Statistics }) {
  const { compact, bodyWidth } = useSize();
  const status = (key: string) => stats.byStatus.find((b) => b.key === key)?.count ?? 0;
  const counts = [
    ["Incidencias", stats.total, c.ink],
    ["Activas", stats.active, c.blue],
    ["Pendientes", status("PENDING"), c.ink],
    ["En curso", status("IN_PROGRESS"), c.teal],
    ["Resueltas o cerradas", status("RESOLVED") + status("CLOSED"), c.green],
    ["Activas de prioridad alta o crítica", stats.urgentActive, c.red],
  ] as const;
  const hours = stats.meanResolutionHours;
  return (
    <Panel style={{ gap: 14 }}>
      <View style={{ flexDirection: "row", flexWrap: "wrap", rowGap: 16, columnGap: 12 }}>
        {counts.map(([name, value, color]) => (
          <Group
            key={name}
            gap={2}
            style={{ flexBasis: compact ? "46%" : bodyWidth < 970 ? "30%" : 125, flexGrow: 1 }}
          >
            <Copy variant="title" color={color} style={l.numeric}>
              {format(value)}
            </Copy>
            <Copy variant="label">{name}</Copy>
          </Group>
        ))}
      </View>
      <View style={l.rule} />
      <View style={l.spread}>
        <Group gap={2}>
          <Caption>Tiempo medio hasta la primera resolución</Caption>
          <Copy variant="subhead" style={l.numeric}>
            {hours === null
              ? "Sin resoluciones"
              : (hours > 0 && hours < 0.01 ? "< 0,01" : format(hours)) +
                " h · " +
                format(stats.resolutionSample) +
                " en la muestra"}
          </Copy>
        </Group>
        <Caption>Indicadores calculados el {when(stats.calculatedAt)} (hora local)</Caption>
      </View>
    </Panel>
  );
}

function Trend({ days }: { days: Statistics["createdDaily"] }) {
  const [details, toggle] = useState(false);
  const max = Math.max(...days.map((d) => d.count));
  if (!days.length) return <Caption>Sin altas para representar.</Caption>;
  return (
    <Group gap={8}>
      <View style={l.spread}>
        <Heading level={3}>Altas por día</Heading>
        <Caption>Máximo diario · {format(max)}</Caption>
      </View>
      <View
        accessible
        role="img"
        accessibilityLabel={
          "Altas por día en hora de Madrid desde " + days[0].date + " hasta " + days[days.length - 1].date
        }
        style={{
          height: 74,
          flexDirection: "row",
          alignItems: "flex-end",
          justifyContent: "space-between",
          gap: 1,
          borderBottomWidth: 1,
          borderColor: c.edge,
        }}
      >
        {days.map(({ date, count }) => (
          <View
            key={date}
            style={{
              flex: 1,
              maxWidth: 44,
              backgroundColor: c.teal,
              height: count ? Math.max(2, (72 * count) / max) : 0,
            }}
          />
        ))}
      </View>
      <View style={l.spread}>
        <Caption>{days[0].date}</Caption>
        {days.length > 1 ? <Caption>{days[days.length - 1].date}</Caption> : null}
      </View>
      <Row>
        <Button
          label={details ? "Ocultar días" : "Ver cifras diarias"}
          kind="quiet"
          expanded={details}
          onPress={() => toggle(!details)}
        />
        <Caption>Hora de Madrid</Caption>
      </Row>
      {details ? (
        <Row>
          {days.map(({ date, count }) => (
            <Copy key={date} style={[l.numeric, { flexBasis: 148, flexGrow: 1 }]} variant="small">
              {date} · {format(count)}
            </Copy>
          ))}
        </Row>
      ) : null}
    </Group>
  );
}

export function Distribution({ stats }: { stats: Statistics }) {
  const [dimension, change] = useState<keyof typeof dimensions>("byStatus");
  return (
    <Panel>
      <Heading>Distribución</Heading>
      <Choices
        label="Agrupar por"
        value={dimension}
        items={options(dimensions)}
        onChange={(v) => change(v as keyof typeof dimensions)}
      />
      {stats[dimension].map((item) => (
        <Group key={item.key ?? (item.other ? "other" : "absent")} gap={5}>
          <View style={l.spread}>
            <Copy variant="label" style={l.fill}>
              {label(item, dimension)}
            </Copy>
            <Copy variant="label" style={l.numeric}>
              {format(item.count)}
            </Copy>
          </View>
          <View style={{ height: 7, borderRadius: 4, backgroundColor: c.blueWash }}>
            <View
              style={{
                height: 7,
                minWidth: 2,
                borderRadius: 4,
                backgroundColor: c.blue,
                width: ((100 * item.count) / stats.total + "%") as `${number}%`,
              }}
            />
          </View>
        </Group>
      ))}
      {!stats.total ? <Caption>Sin incidencias en esta selección.</Caption> : null}
      <View style={l.rule} />
      <Trend days={stats.createdDaily} />
    </Panel>
  );
}
