import { createContext, type PropsWithChildren, type ReactNode, use, useRef, useState } from "react";
import {
  ActivityIndicator,
  Modal,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
  type TextProps,
  type ViewStyle,
  type StyleProp,
  type PressableStateCallbackType,
} from "react-native";
import { Image } from "expo-image";
import { Lucide, type LucideIconName } from "@react-native-vector-icons/lucide";
import type { Href } from "expo-router";
import {
  c,
  font,
  layout as l,
  round,
  space,
  tone,
  type Tone,
  type Variant,
  type as scale,
  useSize,
} from "@/design/tokens";
import { AppLink, LinkSurface } from "./AppLink";

export type IconName = LucideIconName;
export function Icon({
  name,
  size = 19,
  color = c.muted,
}: {
  name: IconName;
  size?: number;
  color?: string;
}) {
  return (
    <Lucide
      name={name}
      size={size}
      color={color}
      accessible={false}
      aria-hidden
      style={{ lineHeight: size + 3, includeFontPadding: false }}
    />
  );
}
export function Brand({ light = false, size = 34 }: { light?: boolean; size?: number }) {
  return (
    <View style={{ flexDirection: "row", alignItems: "center", gap: 9 }}>
      <Image
        source={
          light ? require("../../assets/images/mark-light.png") : require("../../assets/images/mark.png")
        }
        style={{ height: size, width: size }}
        accessible={false}
        accessibilityLabel=""
      />
      <Text
        style={{
          fontFamily: font.heavy,
          color: light ? c.paper : c.ink,
          fontSize: size * 0.68,
          lineHeight: size,
          letterSpacing: -0.85,
        }}
      >
        UrbanPulse
      </Text>
    </View>
  );
}
type CopyProps = TextProps & { variant?: Variant; color?: string };
export function Copy({ variant = "body", color = c.text, style, ...props }: CopyProps) {
  return <Text {...props} style={[scale[variant], { color, flexShrink: 1 }, style]} />;
}
export function Heading({
  level = 2,
  children,
  variant,
  style,
  ...props
}: CopyProps & { level?: 1 | 2 | 3 | 4 }) {
  const { compact } = useSize();
  return (
    <Copy
      role="heading"
      aria-level={level}
      variant={
        variant ?? (level === 1 ? (compact ? "title" : "display") : level === 2 ? "heading" : "subhead")
      }
      color={c.ink}
      style={style}
      {...props}
    >
      {children}
    </Copy>
  );
}
export function Caption({ children, ...props }: CopyProps) {
  return (
    <Copy color={c.muted} variant="small" {...props}>
      {children}
    </Copy>
  );
}
export function Row({ children, style }: { children: ReactNode; style?: StyleProp<ViewStyle> }) {
  return <View style={[l.row, style]}>{children}</View>;
}
export function Group({
  children,
  gap = 16,
  style,
}: PropsWithChildren<{ gap?: number; style?: StyleProp<ViewStyle> }>) {
  return <View style={[{ gap, minWidth: 0 }, style]}>{children}</View>;
}
export function Panel({
  children,
  style,
  flush = false,
}: PropsWithChildren<{ style?: StyleProp<ViewStyle>; flush?: boolean }>) {
  const { compact } = useSize();
  return <View style={[l.panel, !flush && { padding: compact ? 16 : 24, gap: 18 }, style]}>{children}</View>;
}
export function Badge({
  children,
  kind = "neutral",
  icon,
}: PropsWithChildren<{ kind?: Tone; icon?: IconName }>) {
  const [ink, bg] = tone[kind];
  return (
    <View style={[s.badge, { backgroundColor: bg }]}>
      {icon ? <Icon name={icon} color={ink} size={14} /> : null}
      <Copy variant="caption" color={ink}>
        {children}
      </Copy>
    </View>
  );
}
type Kind = "primary" | "secondary" | "quiet" | "danger" | "sun" | "inverse";
const buttons: Record<Kind, readonly [string, string, string, string]> = {
  primary: [c.paper, c.blue, c.blueDark, c.blue],
  secondary: [c.text, c.paper, c.blueWash, c.line],
  quiet: [c.blue, c.transparent, c.blueWash, c.transparent],
  danger: [c.paper, c.red, c.redDark, c.red],
  sun: [c.rail, c.sun, c.sunLight, c.sun],
  inverse: [c.paper, c.transparent, c.railHover, c.transparent],
};
type ActionProps = {
  label: string;
  icon?: IconName;
  end?: IconName;
  kind?: Kind;
  style?: StyleProp<ViewStyle>;
  onlyIcon?: boolean;
};
type ButtonProps = ActionProps & {
  onPress: () => void;
  busy?: boolean;
  disabled?: boolean;
  expanded?: boolean;
};
function appearance(kind: Kind, onlyIcon?: boolean, disabled?: boolean, style?: StyleProp<ViewStyle>) {
  const [, bg, over, border] = buttons[kind];
  return ({ pressed, hovered }: PressableStateCallbackType & { hovered?: boolean }) => [
    s.button,
    onlyIcon && s.square,
    kind === "quiet" && { paddingHorizontal: 8 },
    {
      backgroundColor: disabled ? c.wash : hovered || pressed ? over : bg,
      borderColor: disabled ? c.line : border,
    },
    style,
  ];
}
function Content({
  label,
  icon,
  end,
  onlyIcon,
  busy,
  disabled,
  kind = "primary",
}: ActionProps & { busy?: boolean; disabled?: boolean }) {
  const ink = disabled ? c.muted : buttons[kind][0];
  return (
    <>
      {busy ? (
        <ActivityIndicator accessibilityLabel={label} size="small" color={ink} />
      ) : icon ? (
        <Icon name={icon} color={ink} />
      ) : null}
      {!onlyIcon ? (
        <Copy variant="button" color={ink} style={{ textAlign: "center" }}>
          {label}
        </Copy>
      ) : null}
      {end && !busy ? <Icon name={end} color={ink} size={18} /> : null}
    </>
  );
}
export function Button({ onPress, busy = false, disabled = false, expanded, style, ...props }: ButtonProps) {
  return (
    <Pressable
      role="button"
      accessibilityLabel={props.label}
      accessibilityState={{ busy, disabled: disabled || busy, expanded }}
      disabled={disabled || busy}
      onPress={onPress}
      style={appearance(props.kind ?? "primary", props.onlyIcon, disabled, style)}
    >
      <Content {...props} busy={busy} disabled={disabled} />
    </Pressable>
  );
}
export function Nav({ href, style, replace, ...props }: ActionProps & { href: Href; replace?: boolean }) {
  return (
    <AppLink href={href} asChild replace={replace}>
      <LinkSurface
        accessibilityLabel={props.label}
        appearance={appearance(props.kind ?? "secondary", props.onlyIcon, false, style)}
      >
        <Content {...props} kind={props.kind ?? "secondary"} />
      </LinkSurface>
    </AppLink>
  );
}
export function Back({ href, label }: { href: Href; label: string }) {
  return (
    <Nav
      href={href}
      label={label}
      kind="quiet"
      icon="arrow-left"
      style={{ alignSelf: "flex-start", marginLeft: -8 }}
    />
  );
}
export function Title({
  children,
  description,
  action,
}: PropsWithChildren<{ description?: string; action?: ReactNode }>) {
  return (
    <View style={l.spread}>
      <Group gap={5} style={{ flexGrow: 1, flexShrink: 1, flexBasis: 270 }}>
        <Heading level={1}>{children}</Heading>
        {description ? (
          <Copy color={c.muted} style={{ maxWidth: 680 }}>
            {description}
          </Copy>
        ) : null}
      </Group>
      {action}
    </View>
  );
}
export function Fact({ label, value }: { label: string; value: ReactNode }) {
  return (
    <Group gap={3} style={{ flexBasis: 172, flexGrow: 1, flexShrink: 1 }}>
      <Caption>{label}</Caption>
      {typeof value === "string" || typeof value === "number" ? (
        <Copy selectable variant="label">
          {value}
        </Copy>
      ) : (
        value
      )}
    </Group>
  );
}
export function Split({
  children,
  aside,
  side = 330,
}: PropsWithChildren<{ aside: ReactNode; side?: number }>) {
  const { bodyWidth } = useSize();
  const columns = bodyWidth >= side + 530;
  return (
    <View
      style={{
        flexDirection: columns ? "row" : "column",
        gap: 24,
        alignItems: columns ? "flex-start" : "stretch",
      }}
    >
      <Group gap={24} style={columns ? l.fill : null}>
        {children}
      </Group>
      <Group gap={20} style={columns ? { width: side } : null}>
        {aside}
      </Group>
    </View>
  );
}
export function Notice({
  children,
  kind = "info",
  action,
}: PropsWithChildren<{ kind?: Tone; action?: ReactNode }>) {
  const [color, backgroundColor] = tone[kind];
  return (
    <View
      role={kind === "danger" ? "alert" : "status"}
      accessibilityLiveRegion="polite"
      style={{ padding: 14, backgroundColor, borderRadius: round.control, gap: 8 }}
    >
      <View style={{ flexDirection: "row", alignItems: "flex-start", gap: 9 }}>
        <Icon
          name={
            kind === "success"
              ? "circle-check"
              : kind === "danger" || kind === "warning"
                ? "circle-alert"
                : "info"
          }
          color={color}
        />
        <Copy color={color} selectable>
          {children}
        </Copy>
      </View>
      {action}
    </View>
  );
}
export function Empty({
  title,
  hint,
  icon = "inbox",
  children,
  level = 2,
}: PropsWithChildren<{ title: string; hint?: string; icon?: IconName; level?: 1 | 2 | 3 }>) {
  return (
    <Group gap={9} style={s.empty}>
      <Icon name={icon} size={32} color={c.blue} />
      <Heading level={level} variant={level === 1 ? "heading" : "subhead"} style={{ textAlign: "center" }}>
        {title}
      </Heading>
      {hint ? (
        <Copy color={c.muted} style={{ textAlign: "center", maxWidth: 460 }}>
          {hint}
        </Copy>
      ) : null}
      {children}
    </Group>
  );
}
export function Loading({ label = "Cargando…" }: { label?: string }) {
  return (
    <Group gap={12} style={{ paddingVertical: 16 }}>
      <Row>
        <ActivityIndicator accessibilityLabel={label} color={c.blue} />
        <Copy accessibilityLiveRegion="polite" role="status" color={c.muted}>
          {label}
        </Copy>
      </Row>
      <View style={[s.placeholder, { width: "82%" }]} />
      <View style={[s.placeholder, { width: "57%" }]} />
    </Group>
  );
}
export function Disclosure({
  title,
  children,
  initial = false,
  icon,
}: PropsWithChildren<{ title: string; initial?: boolean; icon?: IconName }>) {
  const [open, setOpen] = useState(initial);
  return (
    <Group gap={8}>
      <Pressable
        role="button"
        accessibilityState={{ expanded: open }}
        onPress={() => setOpen(!open)}
        style={({ pressed }) => [
          l.row,
          { paddingVertical: 10, minHeight: 48, backgroundColor: pressed ? c.blueWash : c.transparent },
        ]}
      >
        {icon ? <Icon name={icon} color={c.blue} /> : null}
        <Copy variant="button" color={c.ink} style={l.fill}>
          {title}
        </Copy>
        <Icon name={open ? "chevron-up" : "chevron-down"} />
      </Pressable>
      {open ? children : null}
    </Group>
  );
}
// Los Modal se presentan fuera de la vista. Ocultarlos también mientras se revalida el acceso.
const Concealed = createContext(false);
export function PrivateView({
  hidden,
  style,
  children,
}: PropsWithChildren<{ hidden: boolean; style?: StyleProp<ViewStyle> }>) {
  const concealed = use(Concealed) || hidden;
  return (
    <Concealed value={concealed}>
      <View aria-hidden={concealed} style={[style, concealed && { display: "none" }]}>
        {children}
      </View>
    </Concealed>
  );
}

export function Dialog({
  visible,
  onCancel,
  title,
  children,
}: PropsWithChildren<{ visible: boolean; onCancel: () => void; title: string }>) {
  const first = useRef<React.ComponentRef<typeof View>>(null);
  const hidden = use(Concealed);
  return (
    <Modal
      visible={visible && !hidden}
      accessibilityLabel={title}
      transparent
      onRequestClose={onCancel}
      onShow={() => first.current?.focus()}
      statusBarTranslucent
    >
      <View style={s.backdrop}>
        <View accessibilityViewIsModal style={s.dialog}>
          <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={{ padding: 22, gap: 18 }}>
            <View style={l.spread}>
              <Heading style={l.fill}>{title}</Heading>
              <Pressable
                ref={first}
                role="button"
                accessibilityLabel="Cerrar ventana"
                style={[s.button, s.square]}
                onPress={onCancel}
              >
                <Icon name="x" />
              </Pressable>
            </View>
            {children}
          </ScrollView>
        </View>
      </View>
    </Modal>
  );
}
export function ConfirmationDialog({
  visible,
  title,
  message,
  onCancel,
  onConfirm,
  confirmLabel,
  cancelLabel = "Cancelar",
  danger,
}: {
  visible: boolean;
  title: string;
  message: string;
  onCancel: () => void;
  onConfirm: () => void;
  confirmLabel: string;
  cancelLabel?: string;
  danger?: boolean;
}) {
  return (
    <Dialog visible={visible} title={title} onCancel={onCancel}>
      <Copy>{message}</Copy>
      <Row style={{ justifyContent: "flex-end" }}>
        <Button label={cancelLabel} kind="secondary" onPress={onCancel} />
        <Button label={confirmLabel} kind={danger ? "danger" : "primary"} onPress={onConfirm} />
      </Row>
    </Dialog>
  );
}
const s = StyleSheet.create({
  button: {
    borderRadius: round.control,
    minHeight: 46,
    minWidth: 44,
    paddingHorizontal: 16,
    paddingVertical: 11,
    borderWidth: 1,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
    gap: 8,
    maxWidth: "100%",
  },
  square: { width: 46, paddingHorizontal: 0, borderColor: c.transparent },
  badge: {
    paddingVertical: 4,
    paddingHorizontal: 10,
    borderRadius: round.sm,
    flexDirection: "row",
    gap: 6,
    alignItems: "center",
    maxWidth: "100%",
  },
  empty: {
    alignItems: "center",
    justifyContent: "center",
    paddingVertical: space.section,
    paddingHorizontal: 16,
  },
  placeholder: { height: 10, borderRadius: 5, backgroundColor: c.line },
  backdrop: {
    flex: 1,
    backgroundColor: c.shade,
    padding: 16,
    alignItems: "center",
    justifyContent: "center",
  },
  dialog: {
    width: "100%",
    maxWidth: 500,
    maxHeight: "85%",
    borderRadius: round.panel,
    backgroundColor: c.paper,
    overflow: "hidden",
  },
});
