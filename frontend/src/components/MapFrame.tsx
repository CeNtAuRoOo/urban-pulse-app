import { useState } from "react";
import { View } from "react-native";
import { layout as l } from "@/design/tokens";
import { type GeoMapProps } from "@/maps/types";
import { Button, Caption, Group, Notice, Row } from "./ui";
import { GeoMap } from "./GeoMap";

export function MapFrame(props: GeoMapProps) {
  const [streets, show] = useState(false);
  const [unavailable, fail] = useState(false);
  const [offline, hide] = useState(false);
  return (
    <Group gap={10}>
      {offline ? (
        <Notice
          kind="warning"
          action={
            <Row>
              <Button label="Cargar mapa" kind="secondary" onPress={() => hide(false)} />
            </Row>
          }
        >
          No se ha podido abrir el mapa. Puedes continuar con los datos de la página.
        </Notice>
      ) : (
        <>
          <GeoMap
            {...props}
            streets={streets}
            onTileError={() => {
              fail(true);
              show(false);
            }}
            onError={() => {
              hide(true);
              props.onError?.();
            }}
          />
          <Caption>
            Contorno simplificado · Unidades Administrativas, descarga 2026-11-10, CC-BY 4.0 ign.es
          </Caption>
          <View style={l.spread}>
            <Caption style={{ flexGrow: 1, flexBasis: 220 }}>
              Al cargar las calles, OpenStreetMap recibe tu dirección IP y la zona visible.
            </Caption>
            <Button
              label={streets ? "Ocultar calles" : "Cargar calles de OpenStreetMap"}
              icon="map"
              kind="secondary"
              onPress={() => {
                fail(false);
                show(!streets);
              }}
            />
          </View>
          {unavailable ? (
            <Notice kind="warning">El callejero no está disponible. Se conserva el mapa local.</Notice>
          ) : null}
        </>
      )}
    </Group>
  );
}
