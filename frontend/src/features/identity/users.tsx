import { useState } from "react";
import { type Href } from "expo-router";
import { View } from "react-native";
import { useActor, useSession } from "@/services/session";
import { permissions } from "@/services/permissions";
import { useAction, usePage, useResource, useViewState } from "@/services/hooks";
import type { Account, User } from "@/types/api";
import { day, flag, initials, roles, shortId } from "@/services/format";
import { c, layout as l, useSize } from "@/design/tokens";
import { ResourceRoute, Restricted } from "@/components/access";
import {
  Back,
  Badge,
  Button,
  Caption,
  ConfirmationDialog,
  Copy,
  Empty,
  Fact,
  Group,
  Heading,
  Nav,
  Panel,
  Row,
  Title,
} from "@/components/ui";
import { ActiveBadge } from "@/components/status";
import { ListData, Data, Feedback, Refresh } from "@/components/data";
import { Cell, Columns, Select, options } from "@/components/forms";
import { Column, Line, Lines } from "@/components/lines";
import { Memberships } from "./memberships";

export function Users() {
  return (
    <Restricted allowed={permissions(useActor()).admin}>
      <Directory />
    </Restricted>
  );
}
function Directory() {
  const { bodyWidth } = useSize(),
    full = bodyWidth > 840;
  const [filters, set] = useViewState("users-filters", { active: "", role: "" });
  const list = usePage<Account>("/users", { role: filters.role, active: flag(filters.active) }, "users");
  function apply(next: typeof filters) {
    set(next);
    list.navigation.reset();
  }
  return (
    <Group gap={22}>
      <Title
        description="Las cuentas conservan sus roles globales y el historial de sus departamentos."
        action={<Nav label="Invitaciones" icon="mail-plus" kind="primary" href="/staff-invitations" />}
      >
        Usuarios
      </Title>
      <Columns>
        <Cell>
          <Select
            label="Rol o pertenencia vigente"
            placeholder="Todos"
            items={options(roles)}
            value={filters.role}
            onChange={(role) => apply({ ...filters, role })}
          />
        </Cell>
        <Cell>
          <Select
            label="Estado de la cuenta"
            placeholder="Todos"
            items={options({ true: "Activa", false: "Inactiva" })}
            value={filters.active}
            onChange={(active) => apply({ ...filters, active })}
          />
        </Cell>
        <View style={{ alignSelf: "flex-end" }}>
          <Refresh {...list} />
        </View>
      </Columns>
      <ListData
        list={list}
        empty={
          <Panel>
            <Empty
              icon="users"
              title="No se han encontrado cuentas"
              hint="Cambia el rol o el estado de la cuenta."
            />
          </Panel>
        }
      >
        {(items) => (
          <Lines
            header={
              full ? (
                <>
                  <Column>Nombre</Column>
                  <Column width={216}>Roles globales</Column>
                  <Column width={145}>Correo</Column>
                  <Column width={120}>Cuenta</Column>
                </>
              ) : undefined
            }
          >
            {items.map((user) => (
              <Line
                key={user.id}
                href={("/users/" + user.id) as Href}
                label={"Ver cuenta de " + user.displayName + " · " + shortId(user.id)}
              >
                {full ? (
                  <View
                    style={{
                      height: 38,
                      width: 38,
                      borderRadius: 19,
                      alignItems: "center",
                      justifyContent: "center",
                      backgroundColor: c.blueWash,
                    }}
                  >
                    <Copy variant="label" color={c.blueDark}>
                      {initials(user.displayName)}
                    </Copy>
                  </View>
                ) : null}
                <Column>
                  <Copy variant="button" color={c.ink}>
                    {user.displayName}
                  </Copy>
                  <Caption>
                    #{shortId(user.id)}
                    {!full ? " · " + user.roles.map((role) => roles[role]).join(", ") : ""}
                  </Caption>
                  {!full ? (
                    <Caption>{user.emailVerified ? "Correo verificado" : "Sin verificar"}</Caption>
                  ) : null}
                </Column>
                {full ? (
                  <>
                    <Column width={216}>
                      <Copy variant="small">{user.roles.map((role) => roles[role]).join(", ")}</Copy>
                    </Column>
                    <Column width={145}>
                      <Copy variant="small">{user.emailVerified ? "Verificado" : "Sin verificar"}</Copy>
                    </Column>
                  </>
                ) : null}
                <Column width={full ? 120 : 100}>
                  <ActiveBadge active={user.active} />
                </Column>
              </Line>
            ))}
          </Lines>
        )}
      </ListData>
    </Group>
  );
}
export function UserDetails() {
  return (
    <Restricted allowed={permissions(useActor()).admin}>
      <ResourceRoute>{(id) => <AccountView id={id} />}</ResourceRoute>
    </Restricted>
  );
}
function AccountView({ id }: { id: string }) {
  const path = "/users/" + id;
  const resource = useResource<User>(path);
  const { api, logout, actor } = useSession();
  const action = useAction(resource.reload);
  const [pending, choose] = useState<User>();
  const submit = () =>
    action.run(async () => {
      if (!pending) return;
      choose(undefined);
      await api<User>(path, { method: "PATCH", body: { active: !pending.active } });
      if (pending.id === actor?.id && pending.active) {
        logout("Has desactivado tu cuenta.");
        return;
      }
      action.setSuccess(pending.active ? "Cuenta desactivada." : "Cuenta reactivada.");
      resource.reload();
    });
  return (
    <Group gap={20}>
      <Back label="Usuarios" href="/users" />
      <Feedback action={action} />
      <Data resource={resource} fallbackTitle="Ficha de usuario">
        {(user) => (
          <Group gap={22}>
            <Title action={<Refresh {...resource} />}>{user.displayName}</Title>
            <Panel>
              <View style={l.spread}>
                <Row>
                  <ActiveBadge active={user.active} />
                  <Badge kind={user.emailVerified ? "success" : "warning"}>
                    {user.emailVerified ? "Correo verificado" : "Correo sin verificar"}
                  </Badge>
                </Row>
                <Button
                  kind="secondary"
                  label={user.active ? "Desactivar cuenta" : "Reactivar cuenta"}
                  icon={user.active ? "user-round-minus" : "user-round-check"}
                  onPress={() => choose(user)}
                  busy={action.busy}
                  disabled={resource.refreshing}
                />
              </View>
              <Row style={{ gap: 20 }}>
                <Fact label="Correo" value={user.email} />
                <Fact label="Fecha de alta" value={day(user.createdAt)} />
                <Fact label="ID de usuario" value={user.id} />
              </Row>
              <Heading variant="subhead">Roles globales</Heading>
              <Row>
                {user.roles.map((role) => (
                  <Badge key={role} kind="info">
                    {roles[role]}
                  </Badge>
                ))}
              </Row>
            </Panel>
            <Memberships userId={user.id} />
          </Group>
        )}
      </Data>
      <ConfirmationDialog
        visible={!!pending}
        title={pending?.active ? "¿Desactivar esta cuenta?" : "¿Reactivar esta cuenta?"}
        message={
          pending?.active
            ? "Se cerrarán las sesiones de " +
              pending.displayName +
              " y se retirarán los trabajos que queden sin personal elegible. Reactivar la cuenta no recuperará esos trabajos."
            : "Se mantendrán las pertenencias vigentes. La persona deberá iniciar sesión de nuevo."
        }
        confirmLabel={pending?.active ? "Desactivar" : "Reactivar"}
        danger={pending?.active}
        onConfirm={submit}
        onCancel={() => choose(undefined)}
      />
    </Group>
  );
}
