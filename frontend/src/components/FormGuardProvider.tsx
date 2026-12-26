import { useLayoutEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from "react";
import { FormGuardContext, type FormGuard } from "../services/form-guard";
import { useSession } from "../services/session";
import { UnsavedChanges } from "../services/unsaved-changes";
import { ConfirmationDialog } from "./ui";
import { Modal, View, ActivityIndicator, Text } from "react-native";

type Props = { children: ReactNode; activeGuardRef: RefObject<FormGuard | null> };

export function FormGuardProvider(props: Props) {
  const { epoch } = useSession();
  return <SessionForms key={epoch} {...props} />;
}

function SessionForms({ children, activeGuardRef }: Props) {
  const [changes] = useState(() => new UnsavedChanges());
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [savePrompt, setSavePrompt] = useState(false);
  const savingLock = useRef(false);
  const pending = useRef<{ action: () => void; id?: string; save?: boolean } | null>(null);
  const guard = useMemo(
    () => ({
      changes,
      request: (action: () => void, id?: string) => {
        if (savingLock.current) return;
        if (!changes.has(id)) {
          action();
          return;
        }
        if (pending.current) return;
        pending.current = { action, id };
        setSavePrompt(false);
        setOpen(true);
      },
      save: (action: () => Promise<void>, id: string) => {
        if (savingLock.current || pending.current) return;
        const execute = async () => {
          savingLock.current = true;
          setSaving(true);
          try {
            await action();
          } finally {
            savingLock.current = false;
            setSaving(false);
          }
        };
        if (!changes.hasOther(id)) {
          void execute();
          return;
        }
        // Conserva cada borrador hasta que se confirme la escritura.
        pending.current = {
          action: () => {
            void execute();
          },
          save: true,
        };
        setSavePrompt(true);
        setOpen(true);
      },
    }),
    [changes]
  );
  useLayoutEffect(() => {
    activeGuardRef.current = guard;
    return () => {
      activeGuardRef.current = null;
    };
  }, [guard, activeGuardRef]);
  return (
    <FormGuardContext.Provider value={guard}>
      {children}
      <ConfirmationDialog
        visible={open}
        title={savePrompt ? "¿Guardar y descartar otros borradores?" : "¿Descartar los cambios?"}
        message={
          savePrompt
            ? "Guardar actualizará el expediente y descartará los cambios de los otros formularios. Si cancelas, se conservará todo y no se enviará nada."
            : "Hay cambios sin guardar. Si continúas, perderás lo que has escrito."
        }
        confirmLabel={savePrompt ? "Guardar y descartar" : "Descartar cambios"}
        cancelLabel="Seguir editando"
        danger
        onCancel={() => {
          pending.current = null;
          setOpen(false);
        }}
        onConfirm={() => {
          const next = pending.current;
          pending.current = null;
          setOpen(false);
          if (next) {
            if (!next.save) changes.clear(next.id);
            next.action();
          }
        }}
      />
      <Modal
        accessibilityLabel="Guardando el expediente"
        visible={saving}
        transparent
        onRequestClose={() => {}}
      >
        <View
          accessibilityViewIsModal
          style={{ flex: 1, backgroundColor: "#102C3A88", alignItems: "center", justifyContent: "center" }}
        >
          <View style={{ padding: 24, gap: 16, borderRadius: 20, backgroundColor: "white" }}>
            <ActivityIndicator accessibilityLabel="Guardando" />
            <Text role="status" accessibilityLiveRegion="polite">
              Guardando el expediente…
            </Text>
          </View>
        </View>
      </Modal>
    </FormGuardContext.Provider>
  );
}
