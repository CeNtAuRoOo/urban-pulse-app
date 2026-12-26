import { useState } from "react";
import { type Href, useRouter } from "expo-router";
import { View } from "react-native";
import { useActor, useSession } from "@/services/session";
import { permissions } from "@/services/permissions";
import { useViewState } from "@/services/hooks";
import { day } from "@/services/format";
import type { Department, Team, Technician } from "@/types/api";
import { c, layout as l, useSize } from "@/design/tokens";
import { Button, Caption, Copy, Empty, Group, Heading, Panel } from "@/components/ui";
import { ActiveBadge } from "@/components/status";
import { ListData } from "@/components/data";
import { Choices, options } from "@/components/forms";
import { Column, Line, Lines } from "@/components/lines";
import { Editor } from "./editor";
import { People } from "./team-members";

import { Eligibility, useDirectory } from "./directory";
export function Organization({ department }: { department: Department }) {
  const path = "/departments/" + department.id;
  const [view, set] = useViewState(path + "-section", "teams");
  const [create, show] = useState(false);
  const { inform } = useSession();
  const router = useRouter();
  const access = permissions(useActor());
  const write = department.active && (access.admin || access.coordinates(department.id));
  if (create && write)
    return (
      <Editor
        path={path + "/teams"}
        kind="teams"
        onCancel={() => show(false)}
        onSaved={(result) => {
          show(false);
          inform("Equipo creado. Ya puedes incorporar personal técnico.", path + "/teams/" + result.id);
          router.push((path + "/teams/" + result.id) as Href);
        }}
      />
    );
  return (
    <Group gap={16}>
      <View style={l.spread}>
        <Choices
          label="Organización"
          value={view}
          items={options({ teams: "Equipos", people: "Personal técnico" })}
          onChange={set}
        />
        {write && view === "teams" ? (
          <Button label="Nuevo equipo" icon="plus" onPress={() => show(true)} />
        ) : null}
      </View>
      {view === "teams" ? <Teams path={path + "/teams"} /> : <Technicians path={path + "/technicians"} />}
    </Group>
  );
}
function Teams({ path }: { path: string }) {
  const { list, controls } = useDirectory<Team>(path);
  const { bodyWidth } = useSize(),
    full = bodyWidth > 840;
  return (
    <Group gap={16}>
      {controls}
      <ListData
        list={list}
        empty={
          <Panel>
            <Empty icon="users" title="No hay equipos en esta selección" />
          </Panel>
        }
      >
        {(items) => (
          <Lines
            header={
              full ? (
                <>
                  <Column>Equipo</Column>
                  <Column width={140}>Creación</Column>
                  <Column width={115}>Estado</Column>
                  <Column width={132}>Disponibilidad</Column>
                </>
              ) : undefined
            }
          >
            {items.map((team) => (
              <Line key={team.id} href={(path + "/" + team.id) as Href} label={team.name + " · " + team.code}>
                <Column>
                  <Copy variant="button" color={c.ink}>
                    {team.name}
                  </Copy>
                  <Caption>{team.code}</Caption>
                  {!full ? <ActiveBadge active={team.active} /> : null}
                </Column>
                {full ? (
                  <>
                    <Column width={140}>
                      <Caption>{day(team.createdAt)}</Caption>
                    </Column>
                    <Column width={115}>
                      <ActiveBadge active={team.active} />
                    </Column>
                  </>
                ) : null}
                <Column width={full ? 132 : 104}>
                  <Eligibility eligible={team.eligible} />
                </Column>
              </Line>
            ))}
          </Lines>
        )}
      </ListData>
    </Group>
  );
}
function Technicians({ path }: { path: string }) {
  const { list, controls } = useDirectory<Technician>(path);
  return (
    <Group gap={16}>
      <Heading>Personal técnico</Heading>
      {controls}
      <People list={list} />
    </Group>
  );
}
