import { type ReactNode } from "react";
import { View } from "react-native";
import { ApiError, errorMessage, type ApiResponse } from "@/services/http";
import { useRetryDelay, type Navigation, type Remote } from "@/services/hooks";
import { layout as l } from "@/design/tokens";
import { Button, Caption, Copy, Group, Heading, Loading, Notice, PrivateView, Row } from "./ui";

export function Failure({ error, retry }: { error: unknown; retry?: () => void }) {
  const delay = useRetryDelay(error);
  if (!error) return null;
  const api = error instanceof ApiError ? error : null;
  return (
    <Group gap={7}>
      <Notice
        kind="danger"
        action={
          retry ? (
            <Row>
              <Button
                kind="secondary"
                label="Volver a consultar"
                icon="refresh-cw"
                disabled={delay > 0}
                onPress={retry}
              />
            </Row>
          ) : undefined
        }
      >
        {errorMessage(error)}
      </Notice>
      {delay ? <Caption>Espera {delay} s antes de repetir esta operación.</Caption> : null}
      {api?.requestId ? <Caption selectable>Referencia de soporte · {api.requestId}</Caption> : null}
    </Group>
  );
}
export function Feedback({ action }: { action: { error: unknown; success: string } }) {
  if (action.error) return <Failure error={action.error} />;
  if (action.success) return <Notice kind="success">{action.success}</Notice>;
  return null;
}
export function Data<T>({
  resource,
  children,
  label,
  fallbackTitle,
}: {
  resource: Remote<T>;
  fallbackTitle?: string;
  children: (data: T) => ReactNode;
  label?: string;
}) {
  if (resource.error)
    return (
      <>
        {fallbackTitle ? <Heading level={1}>{fallbackTitle}</Heading> : null}
        <Failure error={resource.error} retry={resource.reload} />
      </>
    );
  if (resource.loading) return <Loading label={label} />;
  if (!resource.result) return null;
  return <>{children(resource.result.data)}</>;
}
export function DetailData<T>({
  resource,
  title,
  children,
}: {
  resource: Remote<T> & { resetting: boolean };
  title: string;
  children: (snapshot: ApiResponse<T>) => ReactNode;
}) {
  if (resource.resetting || resource.loading) return <Loading />;
  return (
    <>
      {resource.error ? (
        <Group>
          <Heading level={1}>{title}</Heading>
          <Failure error={resource.error} retry={resource.reload} />
          {resource.result ? <Caption>Al volver a consultar podrás continuar con la edición.</Caption> : null}
        </Group>
      ) : null}
      {resource.result ? (
        <PrivateView hidden={!!resource.error}>{children(resource.result)}</PrivateView>
      ) : null}
    </>
  );
}
export function Pager({ nav }: { nav: Navigation }) {
  if (!nav.previous && !nav.next && nav.total === undefined) return null;
  return (
    <View style={l.spread}>
      <Copy variant="small" style={l.numeric}>
        {nav.total !== undefined
          ? `${nav.total.toLocaleString("es-ES")} ${nav.total === 1 ? "resultado" : "resultados"}`
          : "Página " + nav.current}
      </Copy>
      {nav.previous || nav.next ? (
        <Row>
          <Button
            label="Anterior"
            onlyIcon
            icon="chevron-left"
            kind="secondary"
            disabled={!nav.previous}
            onPress={() => nav.previous?.()}
          />
          {nav.pages !== undefined ? (
            <Caption style={l.numeric}>
              {nav.current} de {nav.pages}
            </Caption>
          ) : null}
          <Button
            label="Siguiente"
            onlyIcon
            icon="chevron-right"
            kind="secondary"
            disabled={!nav.next}
            onPress={() => nav.next?.()}
          />
        </Row>
      ) : null}
    </View>
  );
}
export function ListData<T>({
  list,
  children,
  empty,
}: {
  list: Remote<{ data: T[] }> & { navigation: Navigation };
  children: (items: T[]) => ReactNode;
  empty: ReactNode;
}) {
  const nav = list.navigation;
  const restart = list.error instanceof ApiError && list.error.status === 400 && !!nav.previous;
  if (restart)
    return (
      <Notice
        kind="warning"
        action={
          <Row>
            <Button label="Volver al principio" icon="rotate-ccw" kind="secondary" onPress={nav.reset} />
          </Row>
        }
      >
        La continuación ya no es válida. Vuelve a la primera página para actualizar los resultados.
      </Notice>
    );
  return (
    <Data resource={list}>
      {(page) => (
        <Group gap={12}>
          {page.data.length ? children(page.data) : empty}
          <Pager nav={nav} />
        </Group>
      )}
    </Data>
  );
}
export function Refresh({
  reload,
  refreshing,
  label = "Actualizar",
  error,
  onlyIcon,
}: Pick<Remote<unknown>, "refreshing" | "reload"> & { label?: string; error?: unknown; onlyIcon?: boolean }) {
  const delay = useRetryDelay(error);
  return (
    <Button
      kind="secondary"
      icon="refresh-cw"
      onlyIcon={onlyIcon}
      label={label}
      busy={refreshing}
      disabled={delay > 0}
      onPress={reload}
    />
  );
}
