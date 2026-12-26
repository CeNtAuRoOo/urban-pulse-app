import { File, Paths } from "expo-file-system";
import * as Sharing from "expo-sharing";
import { isPickerCacheCopy, TemporaryFile } from "../services/temporary-file";

export async function imageUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(new Error("No se pudo visualizar la imagen."));
    reader.readAsDataURL(blob);
  });
}
export function releaseImage(_uri: string) {
  /* La URI data: se libera al desmontar la imagen. */
}
export async function saveImage(blob: Blob, name: string) {
  if (!(await Sharing.isAvailableAsync())) throw new Error("Este dispositivo no permite compartir archivos.");
  const data = await imageUrl(blob);
  const temporary = new File(
    Paths.cache,
    "urbanpulse-" + Date.now() + "-" + name.replace(/[^a-zA-Z0-9._-]/g, "_")
  );
  temporary.create({ overwrite: false });
  try {
    temporary.write(data.slice(data.indexOf(",") + 1), { encoding: "base64" });
    await Sharing.shareAsync(temporary.uri, { mimeType: blob.type });
  } finally {
    if (temporary.exists) temporary.delete();
  }
}
export function pickerTemporaryFile(uri: string) {
  const owned = isPickerCacheCopy(uri, Paths.cache.uri);
  return new TemporaryFile(async () => {
    if (!owned) return;
    const file = new File(uri);
    if (file.exists) file.delete();
  });
}
