import { useCallback, useRef, useState, useSyncExternalStore } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useSession } from "./session";
import { ApiError, type ApiResponse, type Query, type Service } from "./http";
import { saveView, savedView } from "./navigation";
import type { CursorPage, Page } from "../types/api";

export interface Remote<T> {
  result?: ApiResponse<T>;
  data?: T;
  loading: boolean;
  refreshing: boolean;
  error: unknown;
  reload: () => void;
}
function useRemote<T>(path: string | null, query?: Query, service: Service = "business") {
  const { api, epoch, stage } = useSession();
  const client = useQueryClient();
  const queryKey = [epoch, service, path, query];
  return useQuery({
    queryKey,
    enabled: !!path && stage === "active",
    queryFn: async ({ signal }) => {
      const old = client.getQueryData<ApiResponse<T>>(queryKey);
      // El CORS municipal permite If-Match, pero no If-None-Match entre orígenes web.
      const etag =
        process.env.EXPO_OS !== "web" && path?.match(/^\/reports\/[0-9a-f-]{36}$/i) ? old?.etag : undefined;
      const response = await api<T>(path!, { query, signal, service, etag: etag ?? undefined });
      if (response.status !== 304) return response;
      if (old && etag) return old;
      throw new ApiError(304, "INVALID_RESPONSE");
    },
  });
}
function response<T>(resource: ReturnType<typeof useRemote<T>>, enabled: boolean, preserve = false) {
  const { error } = resource;
  const transient = error instanceof ApiError && error.temporary;
  const result = enabled && (!error || (preserve && transient)) ? resource.data : undefined;
  return {
    result,
    data: result?.data,
    loading: enabled && resource.isPending,
    refreshing: resource.isRefetching,
    error: resource.error,
    reload: async () => {
      if (enabled) await resource.refetch();
    },
  } satisfies Remote<T>;
}
export function useResource<T>(path: string | null, query?: Query, service: Service = "business") {
  return response(useRemote<T>(path, query, service), !!path);
}
/** Una recarga confirmada cierra el editor. Una consulta de recuperación conserva el borrador oculto
 * en fallos de red o de servicio. Un 401, 403 o 404 desmonta el contenido privado.
 */
export function useDetail<T>(path: string) {
  const resource = useRemote<T>(path);
  const [resetting, setResetting] = useState(false);
  const reset = async () => {
    setResetting(true);
    try {
      await resource.refetch();
    } finally {
      setResetting(false);
    }
  };
  const recheck = async () => (await resource.refetch()).isSuccess;
  return { ...response(resource, true, !resetting), reset, resetting, recheck };
}
/** Mantiene solo la posición y filtros locales al volver del detalle. Nunca persiste filas ni permisos. */
export function useViewState<T>(key: string | undefined, initial: T) {
  const [value, setValue] = useState<T>(() => savedView(key, initial));
  const change = useCallback(
    (next: T) => {
      saveView(key, next);
      setValue(next);
    },
    [key]
  );
  return [value, change] as const;
}
export interface Navigation {
  current: number;
  pages?: number;
  total?: number;
  previous?: () => void;
  next?: () => void;
  reset: () => void;
}
export function usePage<T>(path: string | null, query: Query = {}, memory?: string) {
  const key = JSON.stringify([path, query]);
  const [position, setPosition] = useViewState(memory, { key, page: 1 });
  const page = position.key === key ? position.page : 1;
  const resource = useResource<Page<T>>(path, { pageSize: 20, ...query, page });
  const pagination = resource.data?.pagination;
  const go = (n: number) => setPosition({ key, page: n });
  const navigation: Navigation = {
    current: page,
    total: pagination?.totalItems,
    pages: pagination?.totalPages,
    previous: page > 1 ? () => go(page - 1) : undefined,
    next: pagination && page < pagination.totalPages ? () => go(page + 1) : undefined,
    reset: () => go(1),
  };
  return { ...resource, navigation };
}
export function useCursorList<T>(
  path: string | null,
  query: Query = {},
  service: Service = "business",
  memory?: string
) {
  const key = JSON.stringify([service, path, query]);
  const [position, setPosition] = useViewState(memory, { key, cursors: [] as string[] });
  const cursors = position.key === key ? position.cursors : [];
  const resource = useResource<CursorPage<T>>(
    path,
    { pageSize: 20, ...query, cursor: cursors.at(-1) },
    service
  );
  const next = resource.data?.pagination.nextCursor;
  const set = (items: string[]) => setPosition({ key, cursors: items });
  const reset = () => {
    set([]);
    if (!cursors.length) resource.reload();
  };
  const navigation: Navigation = {
    current: cursors.length + 1,
    previous: cursors.length ? () => set(cursors.slice(0, -1)) : undefined,
    next: next ? () => set([...cursors, next]) : undefined,
    reset,
  };
  return { ...resource, reset, navigation };
}
export function useRetryDelay(error: unknown) {
  const until = error instanceof ApiError ? error.retryAt : 0;
  const listen = useCallback(
    (tick: () => void) => {
      if (!until || until <= Date.now()) return () => {};
      const clock = setInterval(() => {
        tick();
        if (Date.now() >= until) clearInterval(clock);
      }, 1000);
      return () => clearInterval(clock);
    },
    [until]
  );
  return useSyncExternalStore(
    listen,
    () => Math.max(0, Math.ceil((until - Date.now()) / 1000)),
    () => 0
  );
}
export function useAction(onUncertain?: () => void | Promise<void>) {
  const lock = useRef(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();
  const [success, setSuccess] = useState("");
  const waiting = useRetryDelay(error) > 0;
  function clear() {
    setError(undefined);
    setSuccess("");
  }
  async function run(action: () => Promise<void>) {
    if (lock.current || (error instanceof ApiError && error.retryAt > Date.now())) return;
    lock.current = true;
    setBusy(true);
    clear();
    try {
      await action();
    } catch (reason) {
      setError(reason);
      if (reason instanceof ApiError && reason.uncertain && onUncertain) await onUncertain();
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }
  return {
    busy,
    waiting,
    error,
    success,
    setSuccess,
    clear,
    run,
    uncertain: error instanceof ApiError && error.uncertain,
  };
}
