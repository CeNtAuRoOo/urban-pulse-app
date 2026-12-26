import type { ReactNode, PropsWithChildren } from "react";
import { Pressable, StyleSheet, View, type StyleProp, type ViewStyle } from "react-native";
import type { Href } from "expo-router";
import { c, layout as l, useSize } from "@/design/tokens";
import { AppLink, LinkSurface } from "./AppLink";
import { Copy, Icon, Panel } from "./ui";

export function Lines({ children, header }: { children: ReactNode; header?: ReactNode }) {
  return (
    <Panel flush style={s.body}>
      {header ? (
        <View style={[s.row, s.header]}>
          {header}
          <View style={s.end} />
        </View>
      ) : null}
      <View role="list">{children}</View>
    </Panel>
  );
}
export function Column({
  children,
  width,
  style,
}: PropsWithChildren<{ width?: number; style?: StyleProp<ViewStyle> }>) {
  return (
    <View style={[width ? { width } : l.fill, { alignItems: "flex-start", gap: 3 }, style]}>
      {typeof children === "string" ? (
        <Copy variant="caption" color={c.muted}>
          {children}
        </Copy>
      ) : (
        children
      )}
    </View>
  );
}
type Target = { href: Href; onPress?: never } | { href?: never; onPress: () => void };
export function Line({
  children,
  label,
  href,
  onPress,
  selected,
}: PropsWithChildren<{ label: string; selected?: boolean } & Target>) {
  const { compact } = useSize();
  const appearance = ({ pressed, hovered = false }: { pressed: boolean; hovered?: boolean }) => [
    s.row,
    compact && s.compact,
    { backgroundColor: selected ? c.blueWash : pressed || hovered ? c.wash : c.paper },
  ];
  const content = (
    <>
      {children}
      <View style={s.end}>
        <Icon name="chevron-right" size={18} />
      </View>
    </>
  );
  return (
    <View role="listitem" style={l.divider}>
      {href ? (
        <AppLink href={href} asChild>
          <LinkSurface
            accessibilityLabel={process.env.EXPO_OS === "web" ? undefined : label}
            appearance={appearance}
          >
            {content}
          </LinkSurface>
        </AppLink>
      ) : (
        <Pressable
          role="button"
          accessibilityLabel={process.env.EXPO_OS === "web" ? undefined : label}
          accessibilityState={{ selected }}
          onPress={onPress}
          style={appearance}
        >
          {content}
        </Pressable>
      )}
    </View>
  );
}
const s = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    paddingHorizontal: 20,
    paddingVertical: 16,
    gap: 16,
    minHeight: 52,
  },
  compact: { padding: 14, paddingHorizontal: 14, gap: 8 },
  end: { width: 18 },
  header: { backgroundColor: c.wash, minHeight: 44, paddingVertical: 12 },
  body: { overflow: "hidden", borderTopWidth: 0, paddingTop: 1, backgroundColor: c.line },
});
