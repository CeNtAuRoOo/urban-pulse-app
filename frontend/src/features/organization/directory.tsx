import { View } from "react-native";
import { usePage, useViewState } from "@/services/hooks";
import { flag } from "@/services/format";
import { Badge } from "@/components/ui";
import { Refresh } from "@/components/data";
import { Cell, Columns, Select, options } from "@/components/forms";

export function Eligibility({ eligible }: { eligible: boolean }) {
  return <Badge kind={eligible ? "info" : "neutral"}>{eligible ? "Elegible" : "No elegible"}</Badge>;
}
export function useDirectory<T>(path: string) {
  const [filters, set] = useViewState(path + "-filters", { active: "", eligible: "" });
  const list = usePage<T>(
    path,
    { active: flag(filters.active), eligible: flag(filters.eligible) },
    path + "-page"
  );
  function apply(field: keyof typeof filters, value: string) {
    set({ ...filters, [field]: value });
    list.navigation.reset();
  }
  const controls = (
    <Columns>
      <Cell>
        <Select
          label="Vigencia"
          items={options({ true: "Solo activos", false: "Solo inactivos" })}
          value={filters.active}
          placeholder="Todos"
          onChange={(v) => apply("active", v)}
        />
      </Cell>
      <Cell>
        <Select
          label="Disponibilidad"
          items={options({ true: "Elegibles", false: "No elegibles" })}
          value={filters.eligible}
          placeholder="Todas"
          onChange={(v) => apply("eligible", v)}
        />
      </Cell>
      <View style={{ alignSelf: "flex-end" }}>
        <Refresh {...list} />
      </View>
    </Columns>
  );
  return { list, controls };
}
