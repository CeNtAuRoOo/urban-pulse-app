import { useCallback, useEffect, useRef } from "react";
import type { GeoMapProps } from "@/maps/types";
import { useMapBridge, type MapMessage } from "@/maps/bridge";

export function GeoMap(props: GeoMapProps) {
  const frame = useRef<HTMLIFrameElement>(null);
  const send = useCallback(
    (message: MapMessage) => frame.current?.contentWindow?.postMessage(message, window.location.origin),
    []
  );
  const { html, receive } = useMapBridge(props, send);
  useEffect(() => {
    const listener = (e: MessageEvent) => {
      if (e.origin === window.location.origin && e.source === frame.current?.contentWindow) receive(e.data);
    };
    window.addEventListener("message", listener);
    return () => window.removeEventListener("message", listener);
  }, [receive]);
  // srcDoc del mismo origen mantiene el Referer del proveedor. Solo ejecuta el paquete local.
  // Tabulación explícita para que RN Web restaure el foco tras cerrar la selección.
  return (
    <iframe
      ref={frame}
      tabIndex={0}
      title="Mapa interactivo de Málaga"
      srcDoc={html}
      referrerPolicy="strict-origin-when-cross-origin"
      style={{ width: "100%", height: props.height ?? 480, border: 0, borderRadius: 12 }}
    />
  );
}
