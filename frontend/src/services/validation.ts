export const trimJava = (value: string) => value.replace(/^[\u0000-\u0020]+|[\u0000-\u0020]+$/g, "");
export const uuid = (value: string) => /^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(value);
export const lengthOf = (value: string) => Array.from(value).length;
export function textLength(value: string, min: number, max: number, label: string, trim = true) {
  const normalized = trim ? trimJava(value) : value;
  const size = lengthOf(normalized);
  if (size < min || size > max || (min > 0 && !normalized.trim()) || /[\u0000\uD800-\uDFFF]/u.test(value))
    throw new Error(`El campo «${label}» debe tener entre ${min} y ${max} caracteres válidos.`);
  return normalized;
}
export function displayName(value: string) {
  const name = textLength(value, 2, 120, "Nombre");
  if (/\p{Cc}/u.test(name)) throw new Error("El nombre no admite caracteres de control.");
  return name;
}
export function password(value: string) {
  if (
    lengthOf(value) < 8 ||
    new TextEncoder().encode(value).length > 72 ||
    /[\u0000\uD800-\uDFFF]/u.test(value)
  )
    throw new Error("La contraseña debe tener al menos 8 caracteres y como máximo 72 bytes UTF-8.");
  return value;
}
export function emailAddress(value: string) {
  const email = value.trim();
  if (!/^[^@\s]+@[^@\s]+$/.test(email) || lengthOf(email) > 254)
    throw new Error("Escribe un correo electrónico válido.");
  return email;
}
export function nonEmptyPatch(patch: object) {
  if (!Object.keys(patch).length) throw new Error("No hay cambios para guardar.");
}
export function selected(value: string, label: string) {
  if (!uuid(value)) throw new Error(`Selecciona ${label}.`);
  return value;
}
export function decimal(value: string, min: number, max: number, label: string) {
  const normalized = value.trim().replace(",", ".");
  const number = Number(normalized);
  if (
    !/^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/.test(normalized) ||
    !Number.isFinite(number) ||
    number < min ||
    number > max
  )
    throw new Error(`Indica ${label} entre ${min} y ${max}.`);
  return number;
}
