import { useState } from "react";
import { useSession } from "@/services/session";
import { useAction } from "@/services/hooks";
import { useUnsavedChanges } from "@/services/form-guard";
import { ApiError } from "@/services/http";
import {
  Button,
  Caption,
  ConfirmationDialog,
  Copy,
  Group,
  Heading,
  Notice,
  Panel,
  Row,
} from "@/components/ui";
import { Feedback } from "@/components/data";
import { Cell, Columns, Field, Select, options } from "@/components/forms";
import { catalogBody, catalogFields, names, rebaseFields, type Catalog, type Entry } from "./catalog-model";

export function Editor({
  kind,
  path,
  entry,
  onCancel,
  onSaved,
}: {
  kind: Catalog;
  path: string;
  entry?: Entry;
  onCancel: () => void;
  onSaved: (saved: Entry) => void;
}) {
  const { api } = useSession();
  const action = useAction();
  const recovery = useAction();
  const [base, setBase] = useState(entry);
  const [form, set] = useState(() => catalogFields(entry));
  const [confirm, show] = useState(false);
  const [fresh, compare] = useState<Entry>();
  const guard = useUnsavedChanges(JSON.stringify(form) !== JSON.stringify(catalogFields(base)));
  const save = (confirmed = false) =>
    action.run(async () => {
      const body = catalogBody(kind, form, base);
      if (!confirmed && body.active === false && base?.active) {
        show(true);
        return;
      }
      show(false);
      const result = await api<Entry>(path, { method: base ? "PATCH" : "POST", body });
      guard.saved();
      onSaved(result.data);
    });
  const uncertain = action.error instanceof ApiError && action.error.uncertain;
  const conflict = action.error instanceof ApiError && action.error.code === "TEAM_VERSION_CONFLICT";
  const review = () => recovery.run(async () => compare((await api<Entry>(path)).data));
  function rebase() {
    if (!base || !fresh) return;
    set(rebaseFields(base, fresh, form));
    setBase(fresh);
    compare(undefined);
    action.clear();
  }
  const limits = kind === "categories" ? 100 : 120;
  return (
    <Panel>
      <Heading>
        {base ? "Editar " + names[kind].singular.toLocaleLowerCase("es") : names[kind].create}
      </Heading>
      <Columns>
        <Cell basis={280}>
          <Field
            label="Nombre"
            value={form.name}
            onChange={(name) => set({ ...form, name })}
            limit={limits}
          />
        </Cell>
        {kind !== "categories" ? (
          <Cell>
            <Field
              label="Código"
              value={form.code}
              onChange={(code) => set({ ...form, code })}
              limit={20}
              autoCapitalize="characters"
              autoCorrect={false}
            />
          </Cell>
        ) : null}
        <Cell basis={156}>
          <Select
            label="Estado"
            value={String(form.active)}
            items={options({ true: "Activo", false: "Inactivo" })}
            onChange={(value) => set({ ...form, active: value === "true" })}
          />
        </Cell>
      </Columns>
      <Field
        label="Descripción (opcional)"
        multiline
        value={form.description}
        limit={500}
        onChange={(description) => set({ ...form, description })}
      />
      <Feedback action={action} />
      {conflict || uncertain ? (
        <Group>
          {base ? (
            <Button
              label="Consultar la versión actual"
              kind="secondary"
              busy={recovery.busy}
              onPress={review}
            />
          ) : (
            <Caption>Consulta el listado antes de volver a crear una entrada.</Caption>
          )}
          <Feedback action={recovery} />
          {fresh ? (
            <Group>
              <Notice kind="warning">
                Revisa la versión del servidor. Al conservar el borrador solo se mantendrán los campos que
                cambiaste. Tendrás que confirmar el guardado.
              </Notice>
              <Copy>
                {fresh.name}
                {"code" in fresh ? " · " + fresh.code : ""} · {fresh.active ? "Activo" : "Inactivo"}
              </Copy>
              <Copy>{fresh.description || "Sin descripción"}</Copy>
              <Row>
                <Button label="Conservar mi borrador" onPress={rebase} />
              </Row>
            </Group>
          ) : null}
        </Group>
      ) : null}
      <Row>
        <Button
          label={base ? "Guardar cambios" : "Crear"}
          busy={action.busy}
          disabled={conflict || uncertain}
          onPress={() => save()}
          icon="check"
        />
        <Button
          label="Cancelar"
          kind="quiet"
          disabled={action.busy}
          onPress={() => guard.discard(onCancel)}
        />
      </Row>
      <ConfirmationDialog
        visible={confirm}
        danger
        title="¿Desactivar esta entrada?"
        message="Se mantendrá el historial. La entrada dejará de estar disponible para nuevas operaciones."
        onConfirm={() => save(true)}
        onCancel={() => show(false)}
        confirmLabel="Desactivar"
      />
    </Panel>
  );
}
