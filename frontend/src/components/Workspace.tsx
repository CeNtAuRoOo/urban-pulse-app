import { type Href, Slot, usePathname, useRouter, useGlobalSearchParams } from "expo-router";
import { useEffect, useState } from "react";
import { KeyboardAvoidingView, Pressable, ScrollView, StyleSheet, View } from "react-native";
import { useSafeAreaInsets } from "react-native-safe-area-context";
import { c, layout as l, round, useSize } from "@/design/tokens";
import { useActor, useSession } from "@/services/session";
import { permissions } from "@/services/permissions";
import { initials } from "@/services/format";
import { createReportHref, screenTitle } from "@/services/navigation";
import { useFormNavigation } from "@/services/form-guard";
import { AppLink, LinkSurface } from "./AppLink";
import { ScreenScroll } from "./ScreenScroll";
import { Brand, Button, Copy, Dialog, Group, Icon, Nav, Row, type IconName } from "./ui";

interface Tab {
  label: string;
  path: string;
  icon: IconName;
  short?: string;
}
type Menu = { title: string; items: Tab[] }[];
function menuFor(access: ReturnType<typeof permissions>): Menu {
  const operations: Tab[] = [];
  if (access.dashboard)
    operations.push({ path: "/dashboard", icon: "chart-column", label: "Panel municipal", short: "Panel" });
  if (access.staff)
    operations.push(
      { path: "/review", icon: "inbox", label: "Revisar reportes", short: "Revisión" },
      { path: "/incidents", icon: "layers", label: "Incidencias" }
    );
  if (access.coordination.length)
    operations.push({
      path: "/departmental",
      icon: "building-2",
      label: "Mi departamento",
      short: "Mi área",
    });
  if (access.technical.length) operations.push({ path: "/assigned", icon: "hard-hat", label: "Mi trabajo" });
  const administration: Tab[] = [];
  if (access.admin)
    administration.push(
      { path: "/users", icon: "users-round", label: "Usuarios" },
      { path: "/staff-invitations", icon: "mail-plus", label: "Invitaciones" }
    );
  if (access.audit) administration.push({ path: "/audit", icon: "scan-search", label: "Auditoría" });
  return (
    [
      { title: "Gestión municipal", items: operations },
      {
        title: "Ciudad",
        items: [
          { path: "/reports", icon: "files", label: "Mis reportes", short: "Reportes" },
          { path: "/map", icon: "map", label: "Mapa de incidencias", short: "Mapa" },
          { path: "/urban-assets", icon: "landmark", label: "Activos urbanos", short: "Activos" },
        ],
      },
      {
        title: "Organización",
        items: [
          { path: "/departments", icon: "network", label: "Departamentos" },
          { path: "/categories", icon: "tags", label: "Categorías" },
          ...administration,
        ],
      },
    ] satisfies Menu
  ).filter((group) => group.items.length);
}
function TabLink({
  tab,
  active,
  mode,
  onPress,
}: {
  tab: Tab;
  active: boolean;
  mode: "bottom" | "side" | "dialog";
  onPress?: () => void;
}) {
  const bottom = mode === "bottom",
    side = mode === "side";
  const color = side ? (active ? c.paper : c.railText) : active ? c.blue : c.muted;
  return (
    <AppLink href={tab.path as Href} asChild onPress={onPress}>
      <LinkSurface
        accessibilityState={{ selected: active }}
        accessibilityLabel={bottom && tab.short ? tab.short : tab.label}
        appearance={({ pressed, hovered = false }: { pressed: boolean; hovered?: boolean }) => [
          bottom ? s.bottomLink : s.link,
          (active || hovered || pressed) && {
            backgroundColor: side ? c.railHover : active ? c.blueWash : c.wash,
          },
        ]}
      >
        <Icon name={tab.icon} size={bottom ? 21 : 19} color={active && side ? c.sun : color} />
        <Copy
          variant={bottom ? "caption" : "label"}
          color={color}
          style={bottom ? { textAlign: "center" } : l.fill}
        >
          {bottom ? (tab.short ?? tab.label) : tab.label}
        </Copy>
        {active && side ? <View style={s.activeDot} /> : null}
      </LinkSurface>
    </AppLink>
  );
}
function Account({
  onPress,
  side = false,
  mini = false,
}: {
  onPress?: () => void;
  side?: boolean;
  mini?: boolean;
}) {
  const actor = useActor();
  return (
    <AppLink href={"/profile" as Href} asChild onPress={onPress}>
      <LinkSurface
        accessibilityLabel={mini ? "Mi perfil · " + initials(actor.displayName) : undefined}
        appearance={({ pressed, hovered = false }: { pressed: boolean; hovered?: boolean }) => [
          s.account,
          mini && { padding: 4 },
          (pressed || hovered) && { backgroundColor: side ? c.railHover : c.blueWash },
        ]}
      >
        <View style={s.avatar} aria-hidden>
          <Copy color={c.navy} variant="label">
            {initials(actor.displayName)}
          </Copy>
        </View>
        {mini ? null : (
          <Group gap={1} style={l.fill}>
            <Copy variant="label" numberOfLines={2} color={side ? c.paper : c.ink}>
              {actor.displayName}
            </Copy>
            <Copy variant="small" color={side ? c.railText : c.muted}>
              Mi perfil
            </Copy>
          </Group>
        )}
        {mini ? null : <Icon name="chevron-right" color={side ? c.railText : c.muted} size={16} />}
      </LinkSurface>
    </AppLink>
  );
}
function SkipLink() {
  if (process.env.EXPO_OS !== "web") return null;
  return (
    <a
      className="up-skip"
      href="#main-content"
      onClick={(e) => {
        e.preventDefault();
        const el = document.getElementById("main-content");
        if (el) {
          el.tabIndex = -1;
          el.focus();
        }
      }}
    >
      Saltar al contenido
    </a>
  );
}
export function Workspace() {
  const { desktop, gutter, compact } = useSize();
  const { top, bottom, left, right } = useSafeAreaInsets();
  const [open, setOpen] = useState(false);
  const close = () => setOpen(false);
  const { logout, epoch, notice, inform, stage } = useSession();
  const guard = useFormNavigation();
  const router = useRouter();
  const signOut = () => {
    close();
    guard.request(() => {
      logout();
      router.replace("/login");
    });
  };
  const user = useActor(),
    access = permissions(user);
  const groups = menuFor(access);
  const pathname = usePathname();
  const { from } = useGlobalSearchParams();
  const section =
    typeof from === "string" && ["/dashboard", "/departmental", "/review", "/assigned", "/map"].includes(from)
      ? from
      : "/" + pathname.split("/")[1];
  const items = groups.flatMap((g) => g.items);
  const shortcuts = access.staff
    ? ["/dashboard", "/review", "/incidents"]
    : access.coordination.length
      ? ["/dashboard", "/departmental", access.technical.length ? "/assigned" : "/reports"]
      : access.technical.length
        ? ["/dashboard", "/assigned", "/reports"]
        : access.audit
          ? ["/audit", "/reports", "/map"]
          : ["/reports", "/map", "/urban-assets"];
  useEffect(() => {
    if (process.env.EXPO_OS !== "web" || stage !== "active") return;
    const frame = requestAnimationFrame(() => {
      const main = document.getElementById("main-content");
      const heading = main?.querySelector<HTMLElement>('[aria-level="1"],h1');
      document.title = screenTitle(pathname) + " · UrbanPulse";
      const target = heading ?? main;
      if (target) {
        target.tabIndex = -1;
        target.focus({ preventScroll: true });
      }
    });
    return () => cancelAnimationFrame(frame);
  }, [pathname, stage]);
  const menu = (side: boolean) => (
    <Group gap={side ? 22 : 14}>
      {groups.map((group) => (
        <Group key={group.title} gap={3}>
          <Copy variant="caption" color={side ? "#AAC1DE" : c.muted} style={s.group}>
            {group.title.toLocaleUpperCase("es")}
          </Copy>
          {group.items.map((tab) => (
            <TabLink
              key={tab.path}
              tab={tab}
              mode={side ? "side" : "dialog"}
              active={section === tab.path}
              onPress={close}
            />
          ))}
        </Group>
      ))}
    </Group>
  );
  const add =
    pathname !== "/reports/new" ? (
      <Nav
        href={createReportHref(pathname)}
        icon="plus"
        label="Nuevo reporte"
        kind={desktop ? "sun" : "primary"}
        onlyIcon={compact}
      />
    ) : null;
  return (
    <View
      style={[
        s.root,
        {
          paddingLeft: left,
          paddingRight: right,
          paddingTop: top,
          paddingBottom: bottom,
          flexDirection: desktop ? "row" : "column",
        },
      ]}
    >
      <SkipLink />
      {desktop ? (
        <View role="navigation" accessibilityLabel="Principal" style={s.sidebar}>
          <ScrollView
            contentContainerStyle={{ paddingHorizontal: 16, paddingTop: 30, paddingBottom: 18, gap: 26 }}
          >
            <View style={{ paddingLeft: 9 }}>
              <Brand light size={33} />
            </View>
            {add}
            {menu(true)}
          </ScrollView>
          <Group gap={3} style={s.profile}>
            <Account side />
            <Button
              label="Cerrar sesión"
              icon="log-out"
              kind="inverse"
              onPress={signOut}
              style={{ justifyContent: "flex-start" }}
            />
          </Group>
        </View>
      ) : (
        <View role="banner" style={[s.header, { paddingHorizontal: gutter }]}>
          <Brand size={29} />
          <Row>
            {pathname !== "/reports" ? add : null}
            <Account mini />
          </Row>
        </View>
      )}
      <KeyboardAvoidingView behavior={process.env.EXPO_OS === "ios" ? "padding" : undefined} style={l.fill}>
        <ScreenScroll
          screenKey={epoch + "-" + pathname}
          contentContainerStyle={{
            alignItems: "center",
            paddingHorizontal: gutter,
            paddingTop: compact ? 22 : desktop ? 36 : 28,
            paddingBottom: 50,
          }}
        >
          <View role="main" style={{ width: "100%", maxWidth: 1340, minWidth: 0, gap: compact ? 18 : 24 }}>
            {notice ? (
              <View
                style={[
                  l.row,
                  {
                    backgroundColor: c.greenWash,
                    borderRadius: round.control,
                    paddingHorizontal: 14,
                    paddingVertical: 6,
                    flexWrap: "nowrap",
                  },
                ]}
              >
                <Icon name="circle-check" color={c.green} />
                <Copy style={l.fill} color={c.green} accessibilityLiveRegion="polite" role="status">
                  {notice}
                </Copy>
                <Button kind="quiet" label="Entendido" icon="x" onlyIcon onPress={() => inform("")} />
              </View>
            ) : null}
            <Slot key={epoch} />
          </View>
        </ScreenScroll>
      </KeyboardAvoidingView>
      {desktop ? null : (
        <View role="navigation" accessibilityLabel="Principal" style={s.bottom}>
          {shortcuts.map((path) => {
            const tab = items.find((t) => t.path === path);
            return tab ? <TabLink key={path} tab={tab} mode="bottom" active={path === section} /> : null;
          })}
          <Pressable
            role="button"
            accessibilityState={{ expanded: open }}
            onPress={() => setOpen(true)}
            style={s.bottomLink}
          >
            <Icon name="menu" size={21} />
            <Copy variant="caption" color={c.muted}>
              Menú
            </Copy>
          </Pressable>
        </View>
      )}
      <Dialog visible={open} onCancel={close} title="Menú">
        <Account onPress={close} />
        {menu(false)}
        <Button label="Cerrar sesión" kind="secondary" icon="log-out" onPress={signOut} />
      </Dialog>
    </View>
  );
}
const s = StyleSheet.create({
  root: { flex: 1, backgroundColor: c.canvas },
  sidebar: { backgroundColor: c.rail, width: 248 },
  group: { paddingHorizontal: 12, paddingBottom: 5, letterSpacing: 1.05, fontSize: 11 },
  link: {
    flexDirection: "row",
    alignItems: "center",
    gap: 12,
    minHeight: 45,
    paddingHorizontal: 12,
    paddingVertical: 10,
    borderRadius: round.control,
  },
  activeDot: { width: 6, height: 6, backgroundColor: c.sun, borderRadius: 3 },
  profile: { padding: 12, borderTopWidth: 1, borderTopColor: c.railHover },
  account: {
    flexDirection: "row",
    alignItems: "center",
    gap: 10,
    paddingHorizontal: 10,
    paddingVertical: 9,
    borderRadius: round.control,
  },
  avatar: {
    height: 36,
    width: 36,
    borderRadius: 18,
    backgroundColor: "#CAE4F6",
    alignItems: "center",
    justifyContent: "center",
  },
  header: {
    ...l.spread,
    backgroundColor: c.paper,
    paddingVertical: 10,
    borderBottomWidth: 1,
    borderBottomColor: c.line,
  },
  bottom: {
    flexDirection: "row",
    borderTopColor: c.line,
    borderTopWidth: 1,
    backgroundColor: c.paper,
    paddingHorizontal: 5,
    paddingVertical: 6,
  },
  bottomLink: {
    flex: 1,
    paddingVertical: 6,
    alignItems: "center",
    justifyContent: "center",
    borderRadius: round.control,
    gap: 3,
    minHeight: 54,
  },
});
