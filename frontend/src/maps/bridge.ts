import { useCallback, useEffect, useId, useMemo, useRef } from "react";
import { mapDocument } from "./document";
import { isViewport, mapKey, position, type GeoMapProps } from "./types";

export type MapMessage = { channel: string; type: string; payload?: unknown };
const display = (props: GeoMapProps) =>
  props.items?.map((item) => ({
    id: mapKey(item),
    latitude: item.coordinates.latitude,
    longitude: item.coordinates.longitude,
    ...(item.type === "CLUSTER"
      ? { count: item.incidentCount }
      : { title: item.title, exact: item.coordinatePrecision === "EXACT" }),
  })) ?? [];
export function useMapBridge(props: GeoMapProps, send: (message: MapMessage) => void) {
  const channel = useId();
  const current = useRef(props);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const ready = useRef(false);
  const picking = !!props.onPick;
  const html = useMemo(() => mapDocument(channel, picking), [channel, picking]);
  const post = useCallback(
    (type: string, payload: unknown) => send({ channel, type, payload }),
    [send, channel]
  );
  useEffect(() => {
    current.current = props;
  }, [props]);
  useEffect(() => {
    const timeout = setTimeout(() => {
      if (!ready.current) current.current.onError?.();
    }, 8000);
    return () => {
      clearTimeout(timer.current);
      clearTimeout(timeout);
    };
  }, [html]);
  const receive = useCallback(
    (data: MapMessage) => {
      if (!data || data.channel !== channel) return;
      const { type, payload } = data;
      const live = current.current;
      if (type === "ready") {
        ready.current = true;
        post("items", display(live));
        post("highlight", live.highlighted);
        post("streets", !!live.streets);
        post("pin", live.pin);
        if (live.focus) post("focus", live.focus);
      }
      if (type === "viewport" && isViewport(payload)) {
        clearTimeout(timer.current);
        timer.current = setTimeout(() => current.current.onViewport?.(payload), 380);
      }
      if (type === "select") {
        const item = live.items?.find((i) => mapKey(i) === payload);
        if (item) live.onSelect?.(item);
      }
      if (type === "pick" && position(payload)) live.onPick?.(payload);
      if (type === "tileerror" && live.streets) live.onTileError?.();
    },
    [channel, post]
  );
  const { items, focus, streets, pin, highlighted } = props;
  useEffect(() => post("highlight", highlighted), [highlighted, post]);
  useEffect(() => post("items", display({ items })), [items, post]);
  useEffect(() => {
    if (focus) post("focus", focus);
  }, [focus, post]);
  useEffect(() => post("streets", !!streets), [streets, post]);
  useEffect(() => post("pin", pin), [pin, post]);
  return { html, receive };
}
