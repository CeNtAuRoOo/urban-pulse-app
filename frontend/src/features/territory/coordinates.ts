import type { Coordinates } from "@/types/operations";
import { decimal, trimJava } from "@/services/validation";

export function coordinateFields(initial?: Coordinates) {
  return {
    latitude: initial?.latitude.toString() ?? "",
    longitude: initial?.longitude.toString() ?? "",
    accuracy: initial?.accuracyMeters?.toString() ?? "",
  };
}
export type CoordinateFields = ReturnType<typeof coordinateFields>;
export function coordinates(value: CoordinateFields): Coordinates {
  const latitude = decimal(value.latitude, -90, 90, "una latitud");
  const longitude = decimal(value.longitude, -180, 180, "una longitud");
  if (!value.accuracy.trim()) return { latitude, longitude };
  const accuracyMeters = Number(value.accuracy.trim().replace(",", "."));
  if (
    !Number.isFinite(accuracyMeters) ||
    accuracyMeters < 0 ||
    !/^\+?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/.test(value.accuracy.trim().replace(",", "."))
  )
    throw new Error("La precisión debe ser un número de metros igual o superior a cero.");
  return { latitude, longitude, accuracyMeters };
}
export function tryCoordinates(fields: CoordinateFields) {
  try {
    return coordinates(fields);
  } catch {
    return undefined;
  }
}
export function asText(value: Coordinates) {
  return value.latitude.toFixed(6) + ", " + value.longitude.toFixed(6);
}
export function assetType(value: string) {
  const type = trimJava(value);
  if (Array.from(type).length > 64 || /[\p{Cc}\uD800-\uDFFF]/u.test(type))
    throw new Error("El origen admite hasta 64 caracteres sin controles.");
  return type;
}
