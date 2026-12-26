import type { Coordinates, MapFeature } from "@/types/operations";

export interface Viewport {
  minLat: number;
  minLon: number;
  maxLat: number;
  maxLon: number;
  zoom: number;
}
export interface Focus extends Coordinates {
  zoom: number;
}
export interface GeoMapProps {
  items?: MapFeature[];
  highlighted?: string;
  onViewport?: (viewport: Viewport) => void;
  onSelect?: (item: MapFeature) => void;
  onPick?: (coords: Coordinates) => void;
  focus?: Focus;
  pin?: Coordinates;
  height?: number;
  streets?: boolean;
  onTileError?: () => void;
  onError?: () => void;
}
export function normalizeViewport(v: Viewport): Viewport {
  const span = Math.max(v.maxLat - v.minLat, v.maxLon - v.minLon);
  return { ...v, zoom: Math.max(0, Math.min(22, Math.floor(v.zoom), Math.floor(Math.log2(1440 / span)))) };
}
export function isViewport(value: unknown): value is Viewport {
  if (!value || typeof value !== "object") return false;
  const { minLat, minLon, maxLat, maxLon, zoom } = value as Viewport;
  return (
    [minLat, minLon, maxLat, maxLon, zoom].every(Number.isFinite) &&
    minLat >= -90 &&
    maxLat <= 90 &&
    minLon >= -180 &&
    maxLon <= 180 &&
    minLat < maxLat &&
    minLon < maxLon &&
    zoom >= 0 &&
    zoom <= 22
  );
}
export function mapKey(item: MapFeature) {
  return item.type === "CLUSTER" ? item.clusterId : item.incidentId;
}
export function position(value: unknown): value is Coordinates {
  if (!value || typeof value !== "object") return false;
  const { latitude, longitude } = value as Coordinates;
  return (
    Number.isFinite(latitude) &&
    Number.isFinite(longitude) &&
    Math.abs(latitude) <= 90 &&
    Math.abs(longitude) <= 180
  );
}
export const initialViewport: Viewport = {
  minLat: 36.25,
  minLon: -5.65,
  maxLat: 37.35,
  maxLon: -3.65,
  zoom: 8,
};
export const province: Focus = { latitude: 36.81, longitude: -4.68, zoom: 8 };
