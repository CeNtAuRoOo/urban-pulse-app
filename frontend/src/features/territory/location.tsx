import { useMemo, useState } from "react";
import * as Location from "expo-location";
import type { Coordinates } from "@/types/operations";
import { province, type Focus } from "@/maps/types";
import { useAction } from "@/services/hooks";
import { Button, Caption, Group, Heading, Row } from "@/components/ui";
import { Cell, Columns, Field } from "@/components/forms";
import { Feedback } from "@/components/data";
import { MapFrame } from "@/components/MapFrame";
import { coordinateFields, coordinates, tryCoordinates, asText, type CoordinateFields } from "./coordinates";

export function Locate({ onPosition }: { onPosition: (point: Coordinates) => void }) {
  const action = useAction();
  const locate = () =>
    action.run(async () => {
      let point: Location.LocationObject;
      try {
        const access = await Location.requestForegroundPermissionsAsync();
        if (!access.granted) throw new Error();
        point = await Location.getCurrentPositionAsync({ accuracy: Location.Accuracy.High });
      } catch {
        throw new Error(
          "No hemos podido obtener tu ubicación. Revisa los permisos o elige el punto manualmente."
        );
      }
      const { latitude, longitude, accuracy } = point.coords;
      onPosition({
        latitude,
        longitude,
        ...(accuracy !== null && accuracy >= 0 ? { accuracyMeters: accuracy } : {}),
      });
    });
  return (
    <Group gap={8}>
      <Row>
        <Button
          icon="locate-fixed"
          label="Usar mi ubicación"
          kind="secondary"
          busy={action.busy}
          onPress={locate}
        />
      </Row>
      <Feedback action={action} />
    </Group>
  );
}

export function LocationFields({
  value,
  onChange,
  accuracy = true,
}: {
  value: CoordinateFields;
  onChange: (fields: CoordinateFields) => void;
  accuracy?: boolean;
}) {
  const pin = useMemo(() => tryCoordinates(value), [value]);
  const [focus, center] = useState<Focus>(pin ? { ...pin, zoom: 16 } : province);
  const action = useAction();
  const change = (fields: CoordinateFields) => {
    action.clear();
    onChange(fields);
  };
  const place = (point: Coordinates) =>
    change(coordinateFields({ ...point, accuracyMeters: accuracy ? point.accuracyMeters : undefined }));
  const locate = (point: Coordinates) => {
    place(point);
    center({ ...point, zoom: 16 });
  };
  const see = () => action.run(async () => center({ ...coordinates(value), zoom: 16 }));
  return (
    <Group gap={14}>
      <Heading variant="subhead">Ubicación</Heading>
      <Caption>
        Toca el mapa, escribe las coordenadas o utiliza la ubicación de este dispositivo. Comprueba el punto
        antes de enviarlo.
      </Caption>
      <Locate onPosition={locate} />
      <MapFrame
        height={295}
        focus={focus}
        pin={pin}
        onPick={(point) =>
          place({ latitude: +point.latitude.toFixed(7), longitude: +point.longitude.toFixed(7) })
        }
      />
      <Columns>
        <Cell basis={150}>
          <Field
            label="Latitud"
            placeholder="36,7213"
            inputMode="text"
            autoCorrect={false}
            value={value.latitude}
            onChange={(latitude) => change({ ...value, latitude, accuracy: "" })}
          />
        </Cell>
        <Cell basis={150}>
          <Field
            label="Longitud"
            placeholder="-4,4214"
            inputMode="text"
            autoCorrect={false}
            value={value.longitude}
            onChange={(longitude) => change({ ...value, longitude, accuracy: "" })}
          />
        </Cell>
        {accuracy ? (
          <Cell basis={160}>
            <Field
              label="Precisión en m"
              placeholder="Opcional"
              inputMode="decimal"
              value={value.accuracy}
              onChange={(precision) => change({ ...value, accuracy: precision })}
            />
          </Cell>
        ) : null}
      </Columns>
      <Feedback action={action} />
      <Row>
        <Button label="Centrar en el punto" kind="quiet" icon="crosshair" onPress={see} />
        <Button label="Ver provincia" kind="quiet" onPress={() => center({ ...province })} />
      </Row>
    </Group>
  );
}
export function PointLocation({ point, label = "Ubicación" }: { point: Coordinates; label?: string }) {
  const [show, toggle] = useState(false);
  const focus = useMemo(() => ({ ...point, zoom: 16 }), [point]);
  return (
    <Group gap={7}>
      <Heading level={3}>{label}</Heading>
      <Caption selectable>
        {asText(point)}
        {point.accuracyMeters != null ? " · Precisión de " + point.accuracyMeters + " m" : ""}
      </Caption>
      <Row>
        <Button
          label={show ? "Ocultar ubicación" : "Ver ubicación"}
          icon="map-pin"
          expanded={show}
          onPress={() => toggle(!show)}
          kind="quiet"
        />
      </Row>
      {show ? <MapFrame pin={point} focus={focus} height={260} /> : null}
    </Group>
  );
}
