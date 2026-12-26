import { c, font, round } from "@/design/tokens";
import { Copy, Group } from "./ui";
import type { DateProps } from "./date-field";

export function DateField({ label, value, onChange }: DateProps) {
  return (
    <Group gap={6}>
      <Copy variant="label" color={c.ink}>
        {label}
      </Copy>
      <input
        type="date"
        aria-label={label}
        value={value}
        onChange={(event) => onChange(event.target.value)}
        style={{
          width: "100%",
          minWidth: 0,
          minHeight: 48,
          padding: "9px 12px",
          fontFamily: font.body,
          fontSize: 16,
          border: "1px solid " + c.edge,
          borderRadius: round.control,
          color: value ? c.ink : c.muted,
          backgroundColor: c.paper,
        }}
      />
    </Group>
  );
}
