import { useState } from "react";
import type { Query } from "@/services/http";
import { usePage } from "@/services/hooks";
import type { Category, Department } from "@/types/api";
import { Caption, Group, Loading } from "./ui";
import { Failure, Pager } from "./data";
import { Select } from "./forms";

/** Páginas reales sin truncar el catálogo. La selección puede estar fuera de la página visible. */
export function SelectResource<T extends { id: string }>({
  label,
  path,
  query,
  value,
  onChange,
  describe,
  identify,
  placeholder,
  hint,
  include,
}: {
  label: string;
  path: string | null;
  query?: Query;
  value: string;
  onChange: (key: string, item?: T) => void;
  describe: (item: T) => string;
  include?: (item: T) => boolean;
  identify?: (item: T) => string;
  placeholder: string;
  hint?: string;
}) {
  const list = usePage<T>(path, { pageSize: 100, ...query });
  const [picked, setPicked] = useState<{ value: string; label: string }>();
  if (!path) return null;
  if (list.error) return <Failure error={list.error} retry={list.reload} />;
  if (!list.data) return <Loading label={"Cargando " + label.toLowerCase() + "…"} />;
  const key = identify ?? ((row: T) => row.id);
  const choices = include ? list.data.data.filter(include) : list.data.data;
  const items = choices.map((row) => ({ value: key(row), label: describe(row) }));
  if (value && !items.some((i) => i.value === value)) {
    items.unshift(picked?.value === value ? picked : { value, label: "Selección actual · " + value });
  }
  return (
    <Group gap={5}>
      <Select
        label={label}
        value={value}
        placeholder={placeholder}
        items={items}
        hint={hint}
        onChange={(choice) => {
          const row = list.data?.data.find((item) => key(item) === choice);
          if (row) setPicked({ value: choice, label: describe(row) });
          onChange(choice, row);
        }}
      />
      {!choices.length ? (
        <Caption>
          {list.navigation.next || list.navigation.previous
            ? "No hay opciones en esta página."
            : "No hay opciones disponibles."}
        </Caption>
      ) : null}
      {list.navigation.next || list.navigation.previous ? <Pager nav={list.navigation} /> : null}
    </Group>
  );
}
interface CatalogProps {
  kind: "categories" | "departments";
  label?: string;
  value: string;
  onChange: (id: string) => void;
  all?: boolean;
  placeholder?: string;
  hint?: string;
}
export function CatalogSelect({ kind, label, value, onChange, all, placeholder, hint }: CatalogProps) {
  const category = kind === "categories";
  return (
    <SelectResource<Category | Department>
      path={"/" + kind}
      query={all ? {} : { active: true }}
      label={label ?? (category ? "Categoría" : "Departamento")}
      value={value}
      onChange={onChange}
      hint={hint}
      placeholder={placeholder ?? (category ? "Todas" : "Todos")}
      describe={(item) => item.name + (item.active ? "" : " (inactivo)")}
    />
  );
}
