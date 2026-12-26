import { type PropsWithChildren, type ReactNode, useState } from "react";
import { View } from "react-native";
import { c, layout as l } from "@/design/tokens";
import { when } from "@/services/format";
import { useCursorList, useResource } from "@/services/hooks";
import { Button, Caption, Copy, Dialog, Empty, Group, Heading, Icon, Row, type IconName } from "./ui";
import { Data, ListData, Refresh } from "./data";

export function Moment({
  title,
  date,
  icon = "clock-3",
  children,
}: PropsWithChildren<{ title: string; date: string; icon?: IconName }>) {
  return (
    <View style={{ flexDirection: "row", gap: 12 }}>
      <View style={{ alignItems: "center", width: 32 }}>
        <View
          style={{
            height: 32,
            width: 32,
            borderRadius: 16,
            backgroundColor: c.blueWash,
            alignItems: "center",
            justifyContent: "center",
          }}
        >
          <Icon name={icon} color={c.blue} size={16} />
        </View>
        <View style={{ width: 2, flex: 1, minHeight: 12, backgroundColor: c.line }} />
      </View>
      <Group gap={5} style={[l.fill, { paddingBottom: 20, paddingTop: 3 }]}>
        <Copy variant="button" color={c.ink}>
          {title}
        </Copy>
        <Caption>{when(date)}</Caption>
        {children}
      </Group>
    </View>
  );
}
export function Archive<T extends { id: string }>({
  title,
  empty,
  path,
  summary,
  detail,
  icon,
  version,
}: {
  title: string;
  empty: string;
  path: string;
  summary: (item: T) => { title: string; date: string; content?: ReactNode };
  detail: (item: T) => ReactNode;
  icon?: IconName;
  version?: number;
}) {
  const [selected, choose] = useState<string>();
  const list = useCursorList<T>(path);
  const item = useResource<T>(selected ? path + "/" + selected : null);
  return (
    <Group gap={14} key={version}>
      <View style={l.spread}>
        <Heading>{title}</Heading>
        <Refresh reload={list.reset} refreshing={list.refreshing} />
      </View>
      <ListData list={list} empty={<Empty title={empty} icon={icon} />}>
        {(rows) => (
          <View>
            {rows.map((row) => {
              const { title, date, content } = summary(row);
              return (
                <Moment title={title} date={date} icon={icon} key={row.id}>
                  {content}
                  <Row>
                    <Button
                      kind="quiet"
                      label="Ver detalle"
                      end="arrow-up-right"
                      onPress={() => choose(row.id)}
                      style={{ marginLeft: -8 }}
                    />
                  </Row>
                </Moment>
              );
            })}
          </View>
        )}
      </ListData>
      <Dialog title={title} visible={!!selected} onCancel={() => choose(undefined)}>
        <Data resource={item}>
          {(data) => (
            <Group>
              <Heading level={3}>{summary(data).title}</Heading>
              <Caption>{when(summary(data).date)}</Caption>
              {detail(data)}
              <Caption selectable>ID · {data.id}</Caption>
            </Group>
          )}
        </Data>
      </Dialog>
    </Group>
  );
}
