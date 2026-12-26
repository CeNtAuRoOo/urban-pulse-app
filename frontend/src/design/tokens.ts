import { StyleSheet, useWindowDimensions } from "react-native";

export const c = {
  paper: "#FFFFFF",
  canvas: "#F3F6FB",
  wash: "#F7F9FD",
  line: "#DCE4EF",
  edge: "#8596AE",
  ink: "#10294A",
  text: "#273F5F",
  muted: "#526783",
  hint: "#61728A",
  navy: "#102E53",
  rail: "#0D2A4D",
  railText: "#C5D8F2",
  railHover: "#1D406A",
  blue: "#124DC5",
  blueDark: "#0A3899",
  blueWash: "#E8F0FF",
  blueLine: "#BCD1FF",
  sun: "#FF996B",
  sunLight: "#FFB794",
  green: "#00634E",
  greenWash: "#DEF5EB",
  teal: "#147F85",
  amber: "#894200",
  amberWash: "#FFF0D5",
  red: "#A62A36",
  redWash: "#FFE8EA",
  redDark: "#841924",
  violet: "#5B3DA1",
  violetWash: "#F0EAFE",
  shade: "rgba(4,23,48,0.54)",
  transparent: "transparent",
} as const;
export const tone = {
  neutral: [c.muted, "#EAF0F6"],
  info: [c.blueDark, c.blueWash],
  success: [c.green, c.greenWash],
  warning: [c.amber, c.amberWash],
  danger: [c.red, c.redWash],
  special: [c.violet, c.violetWash],
} as const;
export type Tone = keyof typeof tone;
export const font = {
  body: "Manrope_500Medium",
  semi: "Manrope_600SemiBold",
  bold: "Manrope_700Bold",
  heavy: "Manrope_800ExtraBold",
};
export const space = { xs: 4, sm: 8, md: 12, base: 16, lg: 20, xl: 24, xxl: 32, section: 40 };
export const round = { sm: 7, control: 10, panel: 16, large: 22 };
export const type = StyleSheet.create({
  display: { fontFamily: font.heavy, fontSize: 38, lineHeight: 46, letterSpacing: -1.35 },
  title: { fontFamily: font.heavy, fontSize: 30, lineHeight: 38, letterSpacing: -1.05 },
  heading: { fontFamily: font.heavy, fontSize: 21, lineHeight: 29, letterSpacing: -0.55 },
  subhead: { fontFamily: font.bold, fontSize: 17, lineHeight: 24, letterSpacing: -0.25 },
  body: { fontFamily: font.body, fontSize: 15, lineHeight: 23 },
  button: { fontFamily: font.bold, fontSize: 15, lineHeight: 21, letterSpacing: -0.1 },
  label: { fontFamily: font.bold, fontSize: 14, lineHeight: 20 },
  small: { fontFamily: font.body, fontSize: 13, lineHeight: 20 },
  caption: { fontFamily: font.bold, fontSize: 12, lineHeight: 18, letterSpacing: 0.1 },
});
export type Variant = keyof typeof type;
export const layout = StyleSheet.create({
  fill: { flex: 1, minWidth: 0 },
  group: { gap: space.base },
  stack: { gap: space.xl },
  row: { flexDirection: "row", alignItems: "center", gap: space.sm, flexWrap: "wrap" },
  spread: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "space-between",
    gap: space.md,
    flexWrap: "wrap",
  },
  rule: { height: 1, backgroundColor: c.line },
  divider: { borderTopWidth: 1, borderTopColor: c.line },
  panel: { borderRadius: round.panel, borderWidth: 1, borderColor: c.line, backgroundColor: c.paper },
  control: {
    backgroundColor: c.paper,
    borderRadius: round.control,
    borderWidth: 1,
    borderColor: c.edge,
    minHeight: 48,
  },
  numeric: { fontVariant: ["tabular-nums"] },
});
export function useSize() {
  const { width, height, fontScale } = useWindowDimensions();
  const effective = width / Math.max(1, fontScale);
  return {
    width,
    height,
    compact: effective < 650,
    desktop: effective >= 1060,
    wide: effective >= 1240,
    gutter: effective < 650 ? 16 : effective < 1240 ? 26 : 40,
    bodyWidth: effective - (effective >= 1060 ? 248 : 0),
  };
}
