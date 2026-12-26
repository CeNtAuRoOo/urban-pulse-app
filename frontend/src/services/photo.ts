import type { DocumentPickerAsset } from "expo-document-picker";
import type { Evidence } from "@/types/operations";
import { textLength } from "./validation";

export const photoLimit = 5;
export function photoName(photo: Evidence) {
  return "originalFilename" in photo ? photo.originalFilename : photo.fileName;
}
export function photoFile(asset: DocumentPickerAsset) {
  if (asset.size !== undefined && (asset.size <= 0 || asset.size > 10 * 1024 * 1024))
    throw new Error("Selecciona una fotografía de hasta 10 MiB que no esté vacía.");
  const mime = asset.mimeType?.toLowerCase();
  if (mime && mime !== "application/octet-stream" && !["image/jpeg", "image/png"].includes(mime))
    throw new Error("Selecciona una fotografía JPEG o PNG.");
  const name = asset.name.replace(/[\p{Cc}\\/"]/gu, "_").slice(-128);
  return { uri: asset.uri, name: name || "foto", type: mime || "application/octet-stream" };
}
export function photoBody(asset: DocumentPickerAsset, description: string) {
  const output = new FormData();
  const file = photoFile(asset);
  if (asset.file) output.append("file", asset.file, file.name);
  else if (process.env.EXPO_OS === "web") throw new Error("Vuelve a elegir la fotografía.");
  else {
    // React Native acepta una referencia de archivo local en FormData. lib.dom solo declara Blob.
    const native: FormData & { append(key: string, value: typeof file): void } = output as FormData & {
      append(key: string, value: typeof file): void;
    };
    native.append("file", file);
  }
  const caption = textLength(description, 0, 300, "Descripción", false);
  if (caption.trim()) output.append("description", caption);
  return output;
}
