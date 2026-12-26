import { useState } from "react";
import { type Href } from "expo-router";
import { View } from "react-native";
import type { Membership } from "@/types/api";
import { useSession, useActor } from "@/services/session";
import { useAction, useCursorList } from "@/services/hooks";
import { roles, when, flag } from "@/services/format";
import { permissions } from "@/services/permissions";
import { c, layout as l } from "@/design/tokens";
import {
  Badge,
  Button,
  Caption,
  ConfirmationDialog,
  Copy,
  Empty,
  Group,
  Heading,
  Nav,
  Panel,
  Row,
} from "@/components/ui";
import { Choices, options } from "@/components/forms";
import { Feedback, ListData } from "@/components/data";

export function Memberships({ userId }: { userId?: string }) {
  const [active, setActive] = useState("");
  const list = useCursorList<Membership>("/users/" + (userId ?? "me") + "/department-memberships", {
    active: flag(active),
  });
  const actor = useActor();
  const { api, refresh } = useSession();
  const [entry, choose] = useState<Membership>();
  const reload = async () => {
    list.reset();
    if (!userId || userId === actor.id) await refresh();
  };
  const action = useAction(reload);
  const end = () =>
    action.run(async () => {
      if (!entry) return;
      choose(undefined);
      await api("/departments/" + entry.department.id + "/memberships/" + entry.id + "/termination", {
        method: "POST",
      });
      action.setSuccess("Se ha finalizado la pertenencia al departamento.");
      await reload();
    });
  return (
    <Panel>
      <View style={l.spread}>
        <Heading>Pertenencias departamentales</Heading>
        <Choices
          label="Pertenencias"
          value={active}
          onChange={setActive}
          items={options({ "": "Todas", true: "Vigentes", false: "Finalizadas" })}
        />
      </View>
      <Feedback action={action} />
      <ListData list={list} empty={<Empty title="Sin pertenencias en esta selección" icon="building-2" />}>
        {(items) => (
          <Group>
            {items.map((m) => (
              <Group key={m.id} gap={7} style={[l.divider, { paddingTop: 16 }]}>
                <View style={l.spread}>
                  <Heading level={3}>{m.department.name}</Heading>
                  <Badge kind={m.leftAt ? "neutral" : "info"}>
                    {roles[m.role]}
                    {m.leftAt ? " · Finalizada" : ""}
                  </Badge>
                </View>
                {!m.department.active ? <Copy color={c.amber}>Departamento inactivo</Copy> : null}
                <Caption>
                  Alta el {when(m.joinedAt)}
                  {m.leftAt ? "  ·  Baja el " + when(m.leftAt) : ""}
                </Caption>
                <Caption selectable>ID de pertenencia · {m.id}</Caption>
                <Row>
                  <Nav
                    kind="quiet"
                    href={("/departments/" + m.department.id) as Href}
                    label="Ver departamento"
                    end="arrow-up-right"
                  />
                  {permissions(actor).admin && !m.leftAt ? (
                    <Button
                      label="Finalizar pertenencia"
                      kind="secondary"
                      disabled={action.busy || list.refreshing}
                      onPress={() => choose(m)}
                    />
                  ) : null}
                </Row>
              </Group>
            ))}
          </Group>
        )}
      </ListData>
      <ConfirmationDialog
        visible={!!entry}
        title="¿Finalizar la pertenencia?"
        message={
          "Se retirará el permiso en " +
          entry?.department.name +
          " y se cerrarán las adscripciones a sus equipos. Si hay trabajo sin relevo, la baja quedará bloqueada."
        }
        onCancel={() => choose(undefined)}
        onConfirm={end}
        danger
        confirmLabel="Finalizar pertenencia"
      />
    </Panel>
  );
}
