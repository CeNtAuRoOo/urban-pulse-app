import { createContext, useContext, useEffect, useId } from "react";
import { usePreventRemove } from "expo-router";
import type { UnsavedChanges } from "./unsaved-changes";

export type FormGuard = {
  changes: UnsavedChanges;
  request: (action: () => void, id?: string) => void;
  save: (action: () => Promise<void>, id: string) => void;
};
export const FormGuardContext = createContext<FormGuard | null>(null);
export function useFormNavigation() {
  const guard = useContext(FormGuardContext);
  if (!guard) throw new Error("FormGuardProvider is required");
  return guard;
}
export function useUnsavedChanges(dirty: boolean) {
  const guard = useFormNavigation(),
    id = useId();
  useEffect(() => {
    guard.changes.update(id, dirty);
    return () => guard.changes.clear(id);
  }, [guard, id, dirty]);
  // En web protegemos también Atrás y Adelante en el historial del navegador.
  usePreventRemove(process.env.EXPO_OS !== "web" && dirty, ({ repeat }) => guard.request(repeat));
  return {
    discard: (action: () => void) => guard.request(action, id),
    saved: () => guard.changes.clear(id),
    beforeSave: (action: () => Promise<void>) => guard.save(action, id),
  };
}
