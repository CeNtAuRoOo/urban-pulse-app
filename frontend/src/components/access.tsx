import { type PropsWithChildren } from "react";
import { useLocalSearchParams } from "expo-router";
import { useSession } from "@/services/session";
import { uuid } from "@/services/validation";
import { Button, Empty, Nav, Panel, Row } from "./ui";

export function Restricted({ allowed, children }: PropsWithChildren<{ allowed: boolean }>) {
  const { refresh } = useSession();
  return allowed ? (
    <>{children}</>
  ) : (
    <Panel>
      <Empty
        level={1}
        icon="lock-keyhole"
        title="Acceso restringido"
        hint="Este apartado requiere permisos que tu cuenta no tiene en este momento."
      >
        <Row>
          <Nav href="/" label="Ir al inicio" kind="primary" />
          <Button label="Comprobar permisos" onPress={refresh} kind="secondary" />
        </Row>
      </Empty>
    </Panel>
  );
}
export function ResourceRoute({ children }: { children: (id: string) => React.ReactNode }) {
  const { id } = useLocalSearchParams<{ id: string }>();
  if (typeof id !== "string" || !uuid(id))
    return (
      <Panel>
        <Empty level={1} icon="link-2-off" title="Enlace no válido" hint="Abre el recurso desde su listado.">
          <Nav href="/" label="Ir al inicio" />
        </Empty>
      </Panel>
    );
  return <RecordView key={id}>{children(id)}</RecordView>;
}
function RecordView({ children }: PropsWithChildren) {
  return <>{children}</>;
}
