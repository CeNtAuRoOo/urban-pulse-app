import { useState } from "react";
import { type Href, useLocalSearchParams } from "expo-router";
import { View } from "react-native";
import type { Department, Team, TeamMember, Technician } from "@/types/api";
import { useActor, useSession } from "@/services/session";
import { permissions } from "@/services/permissions";
import { usePage, useResource, useAction } from "@/services/hooks";
import { selected, uuid } from "@/services/validation";
import { when, shortId } from "@/services/format";
import { c, layout as l, useSize } from "@/design/tokens";
import { ResourceRoute, Restricted } from "@/components/access";
import {
  Back,
  Badge,
  Button,
  Caption,
  Copy,
  Dialog,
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
import { ActiveBadge } from "@/components/status";
import { Data, Feedback, ListData, Refresh } from "@/components/data";
import { SelectResource } from "@/components/select-resource";
import { Column, Line, Lines } from "@/components/lines";
import { Editor } from "./editor";
import { Eligibility, useDirectory } from "./directory";

export function TeamDetails() {
  return <ResourceRoute>{(id) => <TeamPage id={id} />}</ResourceRoute>;
}
function TeamPage({ id }: { id: string }) {
  const { teamId } = useLocalSearchParams<{ teamId: string }>();
  const access = permissions(useActor());
  const allowed = access.staff || access.coordinates(id);
  const dept = useResource<Department>(allowed ? "/departments/" + id : null);
  return (
    <Restricted allowed={allowed}>
      <Group gap={20}>
        <Back label="Departamento" href={("/departments/" + id) as Href} />
        <Data resource={dept} fallbackTitle="Departamento">
          {(department) =>
            typeof teamId === "string" && uuid(teamId) ? (
              <TeamContent department={department} teamId={teamId} key={teamId} />
            ) : (
              <Empty level={1} title="El identificador del equipo no es válido" />
            )
          }
        </Data>
      </Group>
    </Restricted>
  );
}
function TeamContent({ department, teamId }: { department: Department; teamId: string }) {
  const path = "/departments/" + department.id + "/teams/" + teamId;
  const item = useResource<Team>(path);
  const access = permissions(useActor());
  const write = department.active && (access.admin || access.coordinates(department.id));
  const [editing, set] = useState(false);
  const { inform } = useSession();
  return (
    <Data resource={item} fallbackTitle="Equipo">
      {(team) => (
        <Group gap={20}>
          <Title description={department.name} action={<Refresh {...item} />}>
            {team.name}
          </Title>
          {write && editing ? (
            <Editor
              path={path}
              kind="teams"
              entry={team}
              onCancel={() => set(false)}
              onSaved={() => {
                inform("Equipo actualizado.");
                set(false);
                item.reload();
              }}
            />
          ) : (
            <>
              <Panel>
                <View style={l.spread}>
                  <Row>
                    <Badge>{team.code}</Badge>
                    <ActiveBadge active={team.active} />
                    <Eligibility eligible={team.eligible} />
                  </Row>
                  {write ? (
                    <Button label="Editar equipo" kind="secondary" icon="pencil" onPress={() => set(true)} />
                  ) : null}
                </View>
                {team.description ? <Copy selectable>{team.description}</Copy> : null}
                <Caption selectable>ID de equipo · {team.id}</Caption>
                <Row>
                  <Fact label="Creación" value={when(team.createdAt)} />
                  <Fact label="Actualización" value={when(team.updatedAt)} />
                  <Fact label="Versión del equipo" value={team.version} />
                </Row>
              </Panel>
              <Members path={path + "/members"} team={team} write={write} refresh={item.reload} />
            </>
          )}
        </Group>
      )}
    </Data>
  );
}
function Members({
  path,
  team,
  write,
  refresh,
}: {
  path: string;
  team: Team;
  write: boolean;
  refresh: () => void;
}) {
  const { list, controls } = useDirectory<TeamMember>(path);
  const { api } = useSession();
  const [adding, show] = useState(false);
  const [membership, set] = useState("");
  const refreshBoth = () => {
    refresh();
    return list.reload();
  };
  const action = useAction(refreshBoth);
  const join = () =>
    action.run(async () => {
      const departmentMembershipId = selected(membership, "una pertenencia técnica elegible");
      await api<TeamMember>(path, { method: "POST", body: { departmentMembershipId } });
      action.setSuccess("Persona incorporada al equipo.");
      set("");
      show(false);
      refreshBoth();
    });
  return (
    <Group gap={16}>
      <View style={l.spread}>
        <Heading>Adscripciones</Heading>
        {write && team.active ? (
          <Button
            label={adding ? "Cancelar alta" : "Incorporar persona"}
            kind={adding ? "secondary" : "primary"}
            icon={adding ? "x" : "user-plus"}
            onPress={() => {
              show(!adding);
              action.clear();
              set("");
            }}
          />
        ) : null}
      </View>
      {write && team.active && adding ? (
        <Panel>
          <SelectResource<Technician>
            label="Personal técnico elegible"
            path={"/departments/" + team.departmentId + "/technicians"}
            query={{ eligible: true, active: true }}
            describe={(t) => t.displayName + " · " + shortId(t.id)}
            value={membership}
            onChange={set}
            placeholder="Elige una persona"
          />
          <Row>
            <Button
              label="Incorporar al equipo"
              onPress={join}
              busy={action.busy}
              disabled={action.uncertain || list.refreshing}
            />
          </Row>
        </Panel>
      ) : null}
      <Feedback action={action} />
      {controls}
      <People list={list} path={path} canEnd={write} refresh={refreshBoth} />
    </Group>
  );
}

export function People({
  list,
  path,
  canEnd,
  refresh,
}: {
  list: ReturnType<typeof usePage<Technician>>;
  path?: string;
  canEnd?: boolean;
  refresh?: () => void;
}) {
  const [entry, choose] = useState<Technician>();
  const close = () => choose(undefined);
  const { bodyWidth } = useSize(),
    full = bodyWidth > 820;
  const { api } = useSession();
  const admin = permissions(useActor()).admin;
  const detail = useResource<TeamMember>(path && entry ? path + "/" + entry.id : null);
  const current = path ? detail.data : entry;
  const action = useAction(async () => {
    refresh?.();
    await detail.reload();
  });
  const finish = () =>
    action.run(async () => {
      if (!current || !path) return;
      await api<TeamMember>(path + "/" + current.id + "/termination", { method: "POST" });
      close();
      action.setSuccess("Adscripción finalizada. Se conserva la pertenencia al departamento.");
      refresh?.();
    });
  return (
    <Group>
      {!entry ? <Feedback action={action} /> : null}
      <ListData
        list={list}
        empty={
          <Panel>
            <Empty icon="users-round" title="Sin personal en esta selección" />
          </Panel>
        }
      >
        {(items) => (
          <Lines
            header={
              full ? (
                <>
                  <Column>Nombre</Column>
                  <Column width={165}>Desde</Column>
                  <Column width={115}>Vigencia</Column>
                  <Column width={124}>Disponibilidad</Column>
                </>
              ) : undefined
            }
          >
            {items.map((item) => (
              <Line
                key={item.id}
                label={item.displayName + " · " + shortId(item.id)}
                onPress={() => {
                  action.clear();
                  choose(item);
                }}
              >
                <Column>
                  <Copy variant="button" color={c.ink}>
                    {item.displayName}
                  </Copy>
                  <Caption>#{shortId(item.id)}</Caption>
                  {!full ? <ActiveBadge active={item.active} /> : null}
                </Column>
                {full ? (
                  <>
                    <Column width={165}>
                      <Caption>{when(item.joinedAt)}</Caption>
                    </Column>
                    <Column width={115}>
                      <ActiveBadge active={item.active} />
                    </Column>
                  </>
                ) : null}
                <Column width={full ? 124 : 100}>
                  <Eligibility eligible={item.eligible} />
                </Column>
              </Line>
            ))}
          </Lines>
        )}
      </ListData>
      <Dialog
        title={path ? "Adscripción al equipo" : "Pertenencia técnica"}
        visible={!!entry}
        onCancel={close}
      >
        {path && !current ? <Data resource={detail}>{() => null}</Data> : null}
        {current ? (
          <Group>
            <Heading>{current.displayName}</Heading>
            <Row>
              <ActiveBadge active={current.active} />
              <Eligibility eligible={current.eligible} />
            </Row>
            <Caption selectable>ID de usuario · {current.userId}</Caption>
            {path ? <Caption selectable>ID de adscripción · {current.id}</Caption> : null}
            <Caption selectable>
              ID de pertenencia · {detail.data?.departmentMembershipId ?? current.id}
            </Caption>
            <Copy>Alta el {when(current.joinedAt)}</Copy>
            {current.leftAt ? <Copy>Baja el {when(current.leftAt)}</Copy> : null}
            {admin ? (
              <Nav
                label="Consultar cuenta"
                kind="secondary"
                end="arrow-up-right"
                href={("/users/" + current.userId) as Href}
              />
            ) : null}
            <Feedback action={action} />
            {canEnd && current.active ? (
              <Group>
                <Notice kind="warning">
                  La baja solo afecta al equipo. Para finalizar esta adscripción debe quedar relevo para
                  cualquier trabajo vigente.
                </Notice>
                <Button
                  label="Finalizar adscripción"
                  kind="danger"
                  busy={action.busy}
                  disabled={detail.refreshing}
                  onPress={finish}
                />
              </Group>
            ) : null}
          </Group>
        ) : null}
      </Dialog>
    </Group>
  );
}
