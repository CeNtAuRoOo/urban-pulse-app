import { useState } from "react";
import { type Href, useRouter } from "expo-router";
import { View } from "react-native";
import { useActor, useSession } from "@/services/session";
import { permissions } from "@/services/permissions";
import { usePage, useResource, useViewState } from "@/services/hooks";
import { flag, shortId } from "@/services/format";
import type { Category, Department } from "@/types/api";
import { c, layout as l, useSize } from "@/design/tokens";
import { ResourceRoute } from "@/components/access";
import { Back, Badge, Button, Caption, Copy, Empty, Group, Panel, Row, Title } from "@/components/ui";
import { ActiveBadge } from "@/components/status";
import { ListData, Data, Refresh } from "@/components/data";
import { Choices, options } from "@/components/forms";
import { Column, Line, Lines } from "@/components/lines";
import { names } from "./catalog-model";
import { Editor } from "./editor";
import { Organization } from "./teams";

type Kind = "categories" | "departments";
export function Categories() {
  return <Catalog kind="categories" />;
}
export function Departments() {
  return <Catalog kind="departments" />;
}
export function DepartmentDetails() {
  return <ResourceRoute>{(id) => <Details kind="departments" id={id} />}</ResourceRoute>;
}
export function CategoryDetails() {
  return <ResourceRoute>{(id) => <Details kind="categories" id={id} />}</ResourceRoute>;
}

function Catalog({ kind }: { kind: Kind }) {
  const { bodyWidth } = useSize(),
    full = bodyWidth > 875;
  const { inform } = useSession();
  const access = permissions(useActor());
  const router = useRouter();
  const path = "/" + kind;
  const [active, setActive] = useViewState(path + "-status", "");
  const list = usePage<Category | Department>(path, { active: flag(active) }, path + "-page");
  const [open, show] = useState(false);
  const dept = kind === "departments";
  return (
    <Group gap={21}>
      <Title
        description={
          dept
            ? "Consulta las unidades municipales y accede a los equipos que gestionas."
            : "Consulta la clasificación que se utiliza para tramitar incidencias."
        }
        action={
          access.admin && !open ? (
            <Button icon="plus" label={names[kind].create} onPress={() => show(true)} />
          ) : undefined
        }
      >
        {names[kind].plural}
      </Title>
      {open && access.admin ? (
        <Editor
          kind={kind}
          path={path}
          onCancel={() => show(false)}
          onSaved={(result) => {
            show(false);
            inform("Se ha añadido «" + result.name + "» al catálogo.", path + "/" + result.id);
            router.push((path + "/" + result.id) as Href);
          }}
        />
      ) : null}
      <View style={l.spread}>
        <Choices
          label="Estado"
          items={options({ "": "Todos", true: "Activos", false: "Inactivos" })}
          value={active}
          onChange={(value) => {
            setActive(value);
            list.navigation.reset();
          }}
        />
        <Refresh {...list} />
      </View>
      <ListData
        list={list}
        empty={
          <Panel>
            <Empty icon={dept ? "building-2" : "tags"} title="Sin resultados para esta selección" />
          </Panel>
        }
      >
        {(items) => (
          <Lines
            header={
              full ? (
                <>
                  <Column>{names[kind].singular}</Column>
                  <Column>Descripción</Column>
                  <Column width={113}>Estado</Column>
                </>
              ) : undefined
            }
          >
            {items.map((item) => (
              <Line
                key={item.id}
                href={(path + "/" + item.id) as Href}
                label={item.name + " · " + (item.active ? "Activo" : "Inactivo")}
              >
                <Column>
                  <Copy variant="button" color={c.ink}>
                    {item.name}
                  </Copy>
                  <Row>
                    <Caption>{"code" in item ? item.code : "#" + shortId(item.id)}</Caption>
                    {dept && access.coordinates(item.id) ? <Badge kind="info">Coordinación</Badge> : null}
                    {dept && access.technician(item.id) ? (
                      <Badge kind="special">Personal técnico</Badge>
                    ) : null}
                  </Row>
                </Column>
                {full ? (
                  <Column>
                    <Caption numberOfLines={2}>{item.description || "—"}</Caption>
                  </Column>
                ) : null}
                <Column width={full ? 113 : 103}>
                  <ActiveBadge active={item.active} />
                </Column>
              </Line>
            ))}
          </Lines>
        )}
      </ListData>
    </Group>
  );
}
function Details({ kind, id }: { kind: Kind; id: string }) {
  const path = "/" + kind + "/" + id;
  const item = useResource<Category | Department>(path);
  const { refresh, inform } = useSession();
  const access = permissions(useActor());
  const [edit, show] = useState(false);
  return (
    <Group gap={20}>
      <Back label={names[kind].plural} href={("/" + kind) as Href} />
      <Data resource={item} fallbackTitle={kind === "departments" ? "Departamento" : "Categoría"}>
        {(data) => (
          <Group gap={20}>
            <Title action={<Refresh {...item} />}>{data.name}</Title>
            {edit && access.admin ? (
              <Editor
                kind={kind}
                entry={data}
                path={path}
                onCancel={() => show(false)}
                onSaved={() => {
                  show(false);
                  inform("Cambios guardados.");
                  item.reload();
                  if (kind === "departments") void refresh();
                }}
              />
            ) : (
              <Panel>
                <View style={l.spread}>
                  <Row>
                    <ActiveBadge active={data.active} />
                    {"code" in data ? <Badge>{data.code}</Badge> : null}
                  </Row>
                  {access.admin ? (
                    <Button label="Editar" icon="pencil" kind="secondary" onPress={() => show(true)} />
                  ) : null}
                </View>
                {data.description ? (
                  <Copy selectable>{data.description}</Copy>
                ) : (
                  <Caption>Sin descripción</Caption>
                )}
                <Caption selectable>
                  ID de {names[kind].singular.toLocaleLowerCase("es")} · {id}
                </Caption>
              </Panel>
            )}
            {"code" in data && (access.staff || access.coordinates(id)) && !edit ? (
              <Organization department={data} />
            ) : null}
          </Group>
        )}
      </Data>
    </Group>
  );
}
