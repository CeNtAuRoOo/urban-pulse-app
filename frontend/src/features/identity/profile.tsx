import { useState } from "react";
import { View } from "react-native";
import type { Redemption, User } from "@/types/api";
import { useAction } from "@/services/hooks";
import { useActor, useSession } from "@/services/session";
import { useFormNavigation, useUnsavedChanges } from "@/services/form-guard";
import { displayName } from "@/services/validation";
import { initials, roles, when } from "@/services/format";
import { c, layout as l } from "@/design/tokens";
import {
  Badge,
  Button,
  Caption,
  Copy,
  Disclosure,
  Group,
  Heading,
  Panel,
  Row,
  Split,
  Title,
} from "@/components/ui";
import { Feedback, Refresh } from "@/components/data";
import { Field } from "@/components/forms";
import { PasswordForm } from "./password";
import { Credits } from "./credits";
import { Memberships } from "./memberships";

function NameEditor() {
  const user = useActor();
  const [name, set] = useState(user.displayName);
  const { api, refresh } = useSession();
  const action = useAction(refresh);
  const dirty = name !== user.displayName;
  const guard = useUnsavedChanges(dirty);
  const submit = () =>
    action.run(async () => {
      if (!dirty) return;
      const result = await api<User>("/users/me", {
        method: "PATCH",
        body: { displayName: displayName(name) },
      });
      guard.saved();
      set(result.data.displayName);
      action.setSuccess("Nombre actualizado.");
      await refresh();
    });
  return (
    <Group>
      <Field
        label="Nombre visible"
        value={name}
        onChange={set}
        autoComplete="name"
        autoCapitalize="words"
        limit={120}
        onSubmitEditing={submit}
      />
      <Feedback action={action} />
      <Row>
        <Button label="Guardar nombre" onPress={submit} busy={action.busy} disabled={!dirty} />
        {dirty ? <Button label="Cancelar" kind="quiet" onPress={() => set(user.displayName)} /> : null}
      </Row>
    </Group>
  );
}
function Redeem() {
  const [value, set] = useState("");
  const { api, refresh, inform } = useSession();
  const action = useAction(refresh);
  const guard = useFormNavigation();
  const submit = () =>
    guard.request(
      () =>
        void action.run(async () => {
          const invitationCode = value.trim();
          if (!/^[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]$/.test(invitationCode))
            throw new Error("Pega el código completo de 43 caracteres que recibiste por correo.");
          const result = await api<Redemption>("/users/me/staff-invitation-redemptions", {
            method: "POST",
            body: { invitationCode },
          });
          set("");
          inform(
            "Invitación canjeada. Ya tienes el permiso de " +
              roles[result.data.role].toLocaleLowerCase("es") +
              "."
          );
          await refresh();
        })
    );
  return (
    <Panel>
      <Heading>Invitación municipal</Heading>
      <Copy>Usa el código enviado a tu correo para incorporar un permiso a esta cuenta.</Copy>
      <Field
        label="Código de invitación"
        secureTextEntry
        autoCapitalize="none"
        autoComplete="off"
        autoCorrect={false}
        spellCheck={false}
        value={value}
        onChange={set}
        onSubmitEditing={submit}
      />
      <Feedback action={action} />
      <Button
        label="Canjear invitación"
        icon="mail-check"
        busy={action.busy}
        disabled={action.waiting}
        onPress={submit}
        kind="secondary"
      />
    </Panel>
  );
}
export function Profile() {
  const user = useActor();
  const { refresh, logout } = useSession();
  const guard = useFormNavigation();
  const check = useAction();
  return (
    <Group gap={22}>
      <Title
        action={
          <Refresh reload={() => check.run(refresh)} refreshing={check.busy} label="Actualizar permisos" />
        }
      >
        Mi perfil
      </Title>
      <Split
        side={355}
        aside={
          <>
            <Redeem />
            <Panel>
              <Heading>Seguridad</Heading>
              <Disclosure title="Cambiar contraseña" icon="lock-keyhole">
                <PasswordForm />
              </Disclosure>
              <View style={l.rule} />
              <Button
                label="Cerrar sesión"
                icon="log-out"
                kind="secondary"
                onPress={() => guard.request(() => logout())}
              />
            </Panel>
            <Credits />
          </>
        }
      >
        <Panel>
          <Row style={{ gap: 14 }}>
            <View
              style={{
                width: 56,
                height: 56,
                borderRadius: 28,
                alignItems: "center",
                justifyContent: "center",
                backgroundColor: c.blueWash,
              }}
            >
              <Copy variant="heading" color={c.blue}>
                {initials(user.displayName)}
              </Copy>
            </View>
            <Group gap={3} style={{ flex: 1, minWidth: 0 }}>
              <Heading>{user.displayName}</Heading>
              <Copy selectable>{user.email}</Copy>
            </Group>
          </Row>
          <Row>
            {user.roles.map((role) => (
              <Badge key={role} kind="info">
                {roles[role]}
              </Badge>
            ))}
            <Badge kind="success" icon="check">
              Correo verificado
            </Badge>
          </Row>
          <Caption>Cuenta creada el {when(user.createdAt)}</Caption>
          <Caption selectable>ID de cuenta · {user.id}</Caption>
          <View style={l.rule} />
          <NameEditor />
        </Panel>
        <Memberships />
      </Split>
    </Group>
  );
}
