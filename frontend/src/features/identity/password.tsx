import { useState } from "react";
import { useAction } from "@/services/hooks";
import { useSession } from "@/services/session";
import { password } from "@/services/validation";
import { PasswordField } from "@/components/forms";
import { Button, Group } from "@/components/ui";
import { Feedback } from "@/components/data";

export function PasswordForm() {
  const { api, logout, refresh } = useSession();
  const action = useAction(refresh);
  const [current, setCurrent] = useState(""),
    [next, setNext] = useState(""),
    [repeat, setRepeat] = useState("");
  const submit = () =>
    action.run(async () => {
      if (!current) throw new Error("Indica tu contraseña actual.");
      if (next !== repeat) throw new Error("Las contraseñas nuevas no coinciden.");
      await api("/users/me/password-changes", {
        method: "POST",
        body: { currentPassword: current, newPassword: password(next) },
      });
      logout("Contraseña modificada. Inicia sesión con la nueva contraseña.");
    });
  return (
    <Group>
      <PasswordField label="Contraseña actual" value={current} onChange={setCurrent} />
      <PasswordField label="Nueva contraseña" isNew value={next} onChange={setNext} />
      <PasswordField
        label="Repite la nueva contraseña"
        isNew
        value={repeat}
        onChange={setRepeat}
        hint="Se cerrarán todas tus sesiones."
        onSubmitEditing={submit}
      />
      <Feedback action={action} />
      <Button icon="lock-keyhole" label="Guardar contraseña" busy={action.busy} onPress={submit} />
    </Group>
  );
}
