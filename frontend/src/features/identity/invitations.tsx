import { useState } from "react";
import { type Href, useRouter } from "expo-router";
import { View } from "react-native";
import { useActor, useSession } from "@/services/session";
import { permissions } from "@/services/permissions";
import { useAction, usePage, useResource, useViewState } from "@/services/hooks";
import { saveView } from "@/services/navigation";
import { useUnsavedChanges } from "@/services/form-guard";
import type { Department, Invitation, InvitationRequest, InvitationStatus, StaffRole } from "@/types/api";
import { day, roles, when } from "@/services/format";
import { emailAddress, selected } from "@/services/validation";
import { c, layout as l, type Tone, useSize } from "@/design/tokens";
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
  Notice,
  Panel,
  Row,
  Title,
} from "@/components/ui";
import { ListData, Data, Feedback, Refresh } from "@/components/data";
import { Cell, Columns, EmailField, Select, options } from "@/components/forms";
import { CatalogSelect } from "@/components/select-resource";
import { Column, Line, Lines } from "@/components/lines";

const roleOptions = options(roles).filter((item) => item.value !== "CITIZEN");
const statuses: Record<InvitationStatus, string> = {
  ACTIVE: "Activa",
  REDEEMED: "Canjeada",
  REVOKED: "Revocada",
  EXPIRED: "Caducada",
};
const kinds: Record<InvitationStatus, Tone> = {
  ACTIVE: "info",
  REDEEMED: "success",
  REVOKED: "danger",
  EXPIRED: "neutral",
};
const blank = { email: "", role: "", status: "", departmentId: "" };
const inviteHref = (id: string) => ("/staff-invitations/" + id) as Href;

export function Invitations() {
  return (
    <Restricted allowed={permissions(useActor()).admin}>
      <List />
    </Restricted>
  );
}
function List() {
  const { bodyWidth } = useSize(),
    full = bodyWidth > 870;
  const [filters, setFilters] = useViewState("invitation-filters", blank);
  const [draft, set] = useState(filters);
  const [open, toggle] = useState(false);
  const [error, setError] = useState("");
  const list = usePage<Invitation>("/staff-invitations", filters, "invitation-page");
  const count = Object.values(filters).filter(Boolean).length;
  function apply(next: typeof filters) {
    try {
      const data = { ...next, email: next.email.trim() ? emailAddress(next.email) : "" };
      setError("");
      toggle(false);
      setFilters(data);
      set(data);
      list.navigation.reset();
    } catch (error) {
      setError((error as Error).message);
    }
  }
  return (
    <Group gap={20}>
      <Title
        description="Concede un permiso global o departamental mediante un código de un solo uso."
        action={
          <Nav label="Nueva invitación" icon="mail-plus" kind="primary" href="/staff-invitations/new" />
        }
      >
        Invitaciones
      </Title>
      <View style={l.spread}>
        <Row>
          <Button
            label={"Filtros" + (count ? " (" + count + ")" : "")}
            icon="sliders-horizontal"
            kind="secondary"
            expanded={open}
            onPress={() => {
              toggle(!open);
              set(filters);
              setError("");
            }}
          />
          {count ? <Button label="Limpiar" kind="quiet" onPress={() => apply(blank)} /> : null}
        </Row>
        <Refresh {...list} />
      </View>
      {open ? (
        <Panel>
          <Columns>
            <Cell basis={300}>
              <EmailField
                label="Correo exacto"
                autoComplete="off"
                value={draft.email}
                onChange={(email) => set({ ...draft, email })}
                onSubmitEditing={() => apply(draft)}
              />
            </Cell>
            <Cell>
              <Select
                label="Estado"
                placeholder="Todos"
                value={draft.status}
                items={options(statuses)}
                onChange={(status) => set({ ...draft, status })}
              />
            </Cell>
            <Cell>
              <Select
                label="Permiso"
                placeholder="Todos"
                value={draft.role}
                items={roleOptions}
                onChange={(role) => set({ ...draft, role })}
              />
            </Cell>
            <Cell>
              <CatalogSelect
                kind="departments"
                all
                value={draft.departmentId}
                onChange={(departmentId) => set({ ...draft, departmentId })}
              />
            </Cell>
          </Columns>
          {error ? <Notice kind="danger">{error}</Notice> : null}
          <Row>
            <Button label="Aplicar filtros" onPress={() => apply(draft)} />
            <Button label="Restablecer" kind="quiet" onPress={() => apply(blank)} />
          </Row>
        </Panel>
      ) : null}
      <ListData
        list={list}
        empty={
          <Panel>
            <Empty
              icon="mail"
              title={count ? "Sin invitaciones para estos filtros" : "No hay invitaciones"}
            />
          </Panel>
        }
      >
        {(items) => (
          <Lines
            header={
              full ? (
                <>
                  <Column>Destinatario</Column>
                  <Column width={164}>Permiso</Column>
                  <Column width={126}>Estado</Column>
                  <Column width={122}>Caducidad</Column>
                </>
              ) : undefined
            }
          >
            {items.map((item) => (
              <Line
                key={item.id}
                href={inviteHref(item.id)}
                label={
                  item.email +
                  " · " +
                  roles[item.role] +
                  " · " +
                  statuses[item.status] +
                  " · " +
                  when(item.createdAt)
                }
              >
                <Column>
                  <Copy variant="button" color={c.ink}>
                    {item.email}
                  </Copy>
                  <Caption>{when(item.createdAt)}</Caption>
                  {!full ? <Caption>{roles[item.role]}</Caption> : null}
                </Column>
                {full ? (
                  <Column width={164}>
                    <Copy variant="small">{roles[item.role]}</Copy>
                  </Column>
                ) : null}
                <Column width={full ? 126 : 100}>
                  <Badge kind={kinds[item.status]}>{statuses[item.status]}</Badge>
                </Column>
                {full ? (
                  <Column width={122}>
                    <Copy variant="small">{day(item.expiresAt)}</Copy>
                  </Column>
                ) : null}
              </Line>
            ))}
          </Lines>
        )}
      </ListData>
    </Group>
  );
}
export function NewInvitation() {
  return (
    <Restricted allowed={permissions(useActor()).admin}>
      <Create />
    </Restricted>
  );
}
function Create() {
  const { api, inform } = useSession();
  const router = useRouter();
  const action = useAction();
  const [email, setEmail] = useState("");
  const [role, setRole] = useState<StaffRole | "">("");
  const [departmentId, setDept] = useState("");
  const guard = useUnsavedChanges(!!(email || role));
  const [request, confirm] = useState<InvitationRequest>();
  const check = () =>
    action.run(async () => {
      const address = emailAddress(email);
      if (!role) throw new Error("Selecciona el permiso que quieres conceder.");
      if (role === "DEPARTMENT_COORDINATOR" || role === "TECHNICIAN")
        confirm({ email: address, role, departmentId: selected(departmentId, "un departamento activo") });
      else confirm({ email: address, role });
    });
  const [submitted, remember] = useState<InvitationRequest>();
  const create = () =>
    action.run(async () => {
      if (!request) return;
      confirm(undefined);
      remember(request);
      const result = await api<Invitation>("/staff-invitations", { method: "POST", body: request });
      guard.saved();
      setEmail("");
      setRole("");
      inform(
        "Invitación emitida. Si el correo no llega, revócala antes de crear otra.",
        "/staff-invitations/" + result.data.id
      );
      router.replace(inviteHref(result.data.id));
    });
  function verify() {
    if (!submitted) return;
    saveView("invitation-filters", { ...blank, ...submitted });
    saveView("invitation-page", { key: "", page: 1 });
    guard.saved();
    router.replace("/staff-invitations");
  }
  return (
    <Group gap={20} style={{ maxWidth: 730 }}>
      <Back href="/staff-invitations" label="Invitaciones" />
      <Title description="Solo la cuenta con este correo verificado podrá canjear el código en su perfil.">
        Nueva invitación
      </Title>
      <Panel>
        <EmailField label="Correo del destinatario" autoComplete="off" value={email} onChange={setEmail} />
        <Select
          label="Permiso"
          placeholder="Selecciona un permiso"
          items={roleOptions}
          value={role}
          onChange={(value) => {
            setRole(value as StaffRole | "");
            setDept("");
          }}
        />
        {role === "DEPARTMENT_COORDINATOR" || role === "TECHNICIAN" ? (
          <CatalogSelect
            kind="departments"
            value={departmentId}
            onChange={setDept}
            placeholder="Elige un departamento activo"
          />
        ) : null}
        {role === "ADMIN" ? (
          <Notice kind="warning">
            El permiso de administración incluye el control de usuarios e invitaciones y la consulta de
            auditoría.
          </Notice>
        ) : null}
        <Feedback action={action} />
        <Row>
          {action.uncertain ? (
            <Button label="Consultar invitaciones enviadas" kind="secondary" icon="search" onPress={verify} />
          ) : (
            <Button
              label="Revisar invitación"
              icon="mail-plus"
              busy={action.busy}
              disabled={action.waiting}
              onPress={check}
            />
          )}
        </Row>
      </Panel>
      <ConfirmationDialog
        visible={!!request}
        title="¿Emitir la invitación?"
        message={
          request
            ? "Se solicitará el envío del permiso de " +
              roles[request.role].toLocaleLowerCase("es") +
              " a " +
              request.email +
              ". La entrega por correo puede tardar."
            : ""
        }
        confirmLabel="Emitir invitación"
        onCancel={() => confirm(undefined)}
        onConfirm={create}
      />
    </Group>
  );
}
export function InvitationDetails() {
  return (
    <Restricted allowed={permissions(useActor()).admin}>
      <ResourceRoute>{(id) => <Details id={id} />}</ResourceRoute>
    </Restricted>
  );
}
function Details({ id }: { id: string }) {
  const path = "/staff-invitations/" + id;
  const resource = useResource<Invitation>(path);
  const departmentId = resource.data?.departmentId;
  const department = useResource<Department>(departmentId ? "/departments/" + departmentId : null);
  const { api } = useSession();
  const action = useAction(resource.reload);
  const [confirm, show] = useState(false);
  const revoke = () =>
    action.run(async () => {
      show(false);
      await api(path + "/revocations", { method: "POST" });
      action.setSuccess("Invitación revocada.");
      resource.reload();
    });
  return (
    <Group gap={18} style={{ maxWidth: 930 }}>
      <Back label="Invitaciones" href="/staff-invitations" />
      <Title action={<Refresh {...resource} />}>Detalle de invitación</Title>
      <Feedback action={action} />
      <Data resource={resource}>
        {(item) => (
          <Panel>
            <View style={l.spread}>
              <Heading>{item.email}</Heading>
              <Badge kind={kinds[item.status]}>{statuses[item.status]}</Badge>
            </View>
            <Row>
              <Fact label="Permiso" value={roles[item.role]} />
              <Fact label="Emisión" value={when(item.createdAt)} />
              <Fact label="Caducidad" value={when(item.expiresAt)} />
            </Row>
            {departmentId ? (
              <Data resource={department}>
                {(dep) => (
                  <Row>
                    <Nav
                      kind="quiet"
                      label={dep.name}
                      href={("/departments/" + departmentId) as Href}
                      end="arrow-up-right"
                    />
                  </Row>
                )}
              </Data>
            ) : null}
            <View style={l.rule} />
            <Caption selectable>ID de invitación · {item.id}</Caption>
            <Caption selectable>Emitida por · {item.createdBy}</Caption>
            {item.redeemedBy ? (
              <Caption selectable>
                Canjeada el {when(item.redeemedAt)} · {item.redeemedBy}
              </Caption>
            ) : null}
            {item.revokedBy ? (
              <Caption selectable>
                Revocada el {when(item.revokedAt)} · {item.revokedBy}
              </Caption>
            ) : null}
            {item.status === "ACTIVE" ? (
              <Row>
                <Button
                  label="Revocar invitación"
                  kind="secondary"
                  icon="ban"
                  busy={action.busy}
                  disabled={resource.refreshing}
                  onPress={() => show(true)}
                />
              </Row>
            ) : null}
          </Panel>
        )}
      </Data>
      <ConfirmationDialog
        visible={confirm}
        danger
        title="¿Revocar la invitación?"
        message="El código dejará de ser válido. Cualquier permiso ya concedido se conserva."
        confirmLabel="Revocar"
        onCancel={() => show(false)}
        onConfirm={revoke}
      />
    </Group>
  );
}
