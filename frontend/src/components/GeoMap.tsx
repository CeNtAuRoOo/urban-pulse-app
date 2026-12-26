import { useCallback, useMemo, useRef } from "react";
import { View } from "react-native";
import { WebView } from "react-native-webview";
import { useMapBridge, type MapMessage } from "@/maps/bridge";
import type { GeoMapProps } from "@/maps/types";

export function GeoMap(props: GeoMapProps) {
  const view = useRef<WebView<object>>(null);
  const send = useCallback((message: MapMessage) => view.current?.postMessage(JSON.stringify(message)), []);
  const { html, receive } = useMapBridge(props, send);
  const source = useMemo(() => ({ html }), [html]);
  return (
    <View style={{ height: props.height ?? 480, borderRadius: 12, overflow: "hidden" }}>
      <WebView<object>
        ref={view}
        source={source}
        originWhitelist={["about:blank"]}
        javaScriptEnabled
        userAgent="UrbanPulse/0.1 (mapa municipal de Malaga)"
        allowFileAccess={false}
        onShouldStartLoadWithRequest={(r) => r.url === "about:blank"}
        onError={props.onError}
        onMessage={(event) => {
          let message: MapMessage;
          try {
            message = JSON.parse(event.nativeEvent.data);
          } catch {
            return;
          }
          receive(message);
        }}
      />
    </View>
  );
}
