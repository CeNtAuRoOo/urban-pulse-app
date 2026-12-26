import { View } from "react-native";
import { c, font, round } from "@/design/tokens";
import type { SelectProps } from "./forms";
import { Icon } from "./ui";

export function PickerControl({ label, value, onChange, items, disabled }: SelectProps) {
  return (
    <View style={{ justifyContent: "center" }}>
      <select
        aria-label={label}
        name={label}
        disabled={disabled}
        value={value}
        onChange={(event) => onChange(event.target.value)}
        style={{
          width: "100%",
          minWidth: 0,
          minHeight: 48,
          padding: "10px 38px 10px 13px",
          fontFamily: font.body,
          fontSize: 16,
          appearance: "none",
          cursor: disabled ? "default" : "pointer",
          border: "1px solid " + c.edge,
          borderRadius: round.control,
          color: value ? c.ink : c.muted,
          backgroundColor: disabled ? c.wash : c.paper,
          textOverflow: "ellipsis",
        }}
      >
        {items.map((item) => (
          <option key={item.value} value={item.value}>
            {item.label}
          </option>
        ))}
      </select>
      <View style={{ position: "absolute", right: 13, pointerEvents: "none" }}>
        <Icon name="chevron-down" size={17} />
      </View>
    </View>
  );
}
