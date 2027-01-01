import { useState } from "react";
import { View } from "react-native";
import { Button, Caption, Group, Notice, Panel, Row } from "@/components/ui";
import { Cell, Columns, options, Select } from "@/components/forms";
import { DateField } from "@/components/date-field";
import { CatalogSelect } from "@/components/select-resource";
import { layout as l } from "@/design/tokens";
import { dateRange } from "@/services/dates";
import { priorities, statusLabels } from "@/services/format";
import type { Statistics } from "@/types/statistics";

export const blank = { status: "", priority: "", categoryId: "", departmentId: "", from: "", to: "" };
export type Selection = typeof blank;

interface FilterProps {
  value: Selection;
  stats?: Statistics;
  onApply: (next: Selection) => void;
}

export function Filters({ value, stats, onApply }: FilterProps) {
  const [open, toggle] = useState(false);
  const [form, edit] = useState(value);
  const [error, fail] = useState("");
  const applied = [
    value.status && statusLabels[value.status as keyof typeof statusLabels],
    value.priority && "Prioridad " + priorities[value.priority as keyof typeof priorities].toLowerCase(),
    value.categoryId && (stats?.byCategory[0]?.name ?? "Una categoría"),
    value.departmentId && (stats?.byDepartment[0]?.name ?? "Un departamento"),
    value.from && "Altas del " + value.from + " al " + value.to + " (Madrid)",
  ].filter(Boolean);
  const count = applied.length;
  function apply(next: Selection) {
    try {
      if (next.from || next.to) dateRange(next.from, next.to, 90);
      fail("");
      toggle(false);
      onApply(next);
    } catch (e) {
      fail((e as Error).message);
    }
  }
  const input = (key: keyof Selection) => ({
    value: form[key],
    onChange: (choice: string) => edit({ ...form, [key]: choice }),
  });
  return (
    <Group gap={12}>
      <View style={l.spread}>
        <Row>
          <Button
            label={count ? "Filtros (" + count + ")" : "Filtros"}
            kind={count ? "primary" : "secondary"}
            expanded={open}
            icon="sliders-horizontal"
            end={open ? "chevron-up" : "chevron-down"}
            onPress={() => {
              fail("");
              edit(value);
              toggle(!open);
            }}
          />
          {count ? <Button label="Limpiar" icon="x" kind="quiet" onPress={() => apply(blank)} /> : null}
        </Row>
        <Caption>{count ? applied.join(" · ") : "Todas las fechas de alta"}</Caption>
      </View>
      {open ? (
        <Panel>
          <Columns>
            <Cell>
              <Select label="Estado" placeholder="Todos" items={options(statusLabels)} {...input("status")} />
            </Cell>
            <Cell>
              <Select
                label="Prioridad"
                placeholder="Todas"
                items={options(priorities)}
                {...input("priority")}
              />
            </Cell>
            <Cell>
              <CatalogSelect kind="categories" all {...input("categoryId")} />
            </Cell>
            <Cell>
              <CatalogSelect kind="departments" all {...input("departmentId")} />
            </Cell>
          </Columns>
          <Columns>
            <Cell>
              <DateField label="Alta desde" {...input("from")} />
            </Cell>
            <Cell>
              <DateField label="Alta hasta" {...input("to")} />
            </Cell>
          </Columns>
          <Caption>Fechas de Madrid, ambas incluidas. Elige hasta 90 días o deja las dos en blanco.</Caption>
          {error ? <Notice kind="danger">{error}</Notice> : null}
          <Row>
            <Button label="Aplicar filtros" onPress={() => apply(form)} />
            <Button label="Cancelar" kind="quiet" onPress={() => toggle(false)} />
          </Row>
        </Panel>
      ) : null}
    </Group>
  );
}
