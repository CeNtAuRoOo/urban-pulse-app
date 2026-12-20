import { useCallback, useEffect, useRef, useState } from "react";
import { useSession } from "./session";
import type { ApiResponse, Query } from "./http";

type CursorPage<T> = { data: T[]; pagination: { pageSize: number; nextCursor: string | null } };

export function useCursorList<T>(path: string | null, query: Query, service: "business" | "audit" = "business") {
  const [cursors, setCursors] = useState<string[]>([]);
  const resource = useResource<CursorPage<T>>(path, { ...query, cursor: cursors.at(-1) }, service);
  const next = resource.result?.data.pagination.nextCursor;
  return {
    ...resource,
    reset: () => setCursors([]),
    navigation: {
      previous: cursors.length ? () => setCursors(cursors.slice(0, -1)) : undefined,
      next: next ? () => setCursors([...cursors, next]) : undefined,
    },
  };
}

export function useResource<T>(path: string | null, query?: Query, service: "business" | "audit" = "business") {
  const { api, session } = useSession();
  const [revision, setRevision] = useState(0);
  const serialized = JSON.stringify(query || {});
  const key = `${session?.user.id}:${service}:${path}:${serialized}:${revision}`;
  const [state, setState] = useState<{
    key: string;
    result?: ApiResponse<T>;
    error?: unknown;
  }>();
  useEffect(() => {
    if (!path) return;
    const controller = new AbortController();
    api<T>(path, { service, query: JSON.parse(serialized), signal: controller.signal })
      .then((result) => {
        if (!controller.signal.aborted) setState({ key, result });
      })
      .catch((error) => {
        if (!controller.signal.aborted) setState({ key, error });
      });
    return () => controller.abort();
  }, [api, path, serialized, key, service]);
  const reload = useCallback(() => setRevision((value) => value + 1), []);
  return {
    result: state?.key === key ? state.result : undefined,
    error: state?.key === key ? state.error : undefined,
    loading: !!path && state?.key !== key,
    reload,
    setResult: (result: ApiResponse<T>) => setState({ key, result }),
  };
}
export function useAction() {
  const lock = useRef(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();
  const [success, setSuccess] = useState("");
  async function run(action: () => Promise<void>) {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    setError(undefined);
    setSuccess("");
    try {
      await action();
    } catch (reason) {
      setError(reason);
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }
  return { busy, error, success, setSuccess, run };
}
