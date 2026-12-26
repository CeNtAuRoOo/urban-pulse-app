import { useState } from "react";
import { useActor, useSession } from "@/services/session";
import { useAction } from "@/services/hooks";
import { useUnsavedChanges } from "@/services/form-guard";
import { ApiError } from "@/services/http";
import { priorities, shortId, statusLabels } from "@/services/format";
import type { Team, Technician } from "@/types/api";
import type { Incident } from "@/types/operations";
import { Button, Caption, Group, Heading, Notice, Row } from "@/components/ui";
import { Feedback } from "@/components/data";
import { Choices, Field, options, Select } from "@/components/forms";
import { CatalogSelect, SelectResource } from "@/components/select-resource";
import { tasks, inTeam, type Task } from "./case-access";
import { command, emptyDraft, type Draft } from "./commands";

const explanations: Record<Task, string> = {
  priority:
    "La justificación permanece en el historial municipal. La prioridad solo puede cambiar antes del primer reparto de trabajo.",
  refer: "El departamento recibirá la incidencia con la prioridad actual y la categoría que elijas.",
  transfer:
    "El departamento anterior dejará de gestionar el expediente. Se mantienen la categoría y la prioridad.",
  assign:
    "El trabajo quedará pendiente de aceptación. Tras la primera asignación se fijan el departamento y la prioridad.",
  replace:
    "Se dará por terminada la asignación vigente, incluso si el trabajo está en curso. El nuevo destino tendrá que aceptar.",
  withdraw:
    "El trabajo volverá a la cola del departamento. El personal asignado perderá el acceso por esta vía.",
  accept: "Al aceptar podrás iniciar el trabajo y aportar fotografías.",
  start: "La incidencia pasará a estar en curso. Para resolverla tendrás que explicar el trabajo realizado.",
  resolve:
    "Comprueba las fotos antes de resolver. Finalizará la asignación y podrías perder el acceso a la incidencia.",
  reopen: "Se devolverá la incidencia al departamento para una nueva asignación.",
  close:
    "El cierre es definitivo. Se impedirá añadir más comentarios. No debe quedar ningún reporte pendiente de revisión.",
};
export const success: Record<Task, string> = {
  priority: "Prioridad actualizada.",
  refer: "Incidencia derivada al departamento.",
  transfer: "Departamento actualizado.",
  assign: "Trabajo asignado. Falta la aceptación del personal técnico.",
  replace: "Asignación sustituida. El nuevo destino debe aceptar el trabajo.",
  withdraw: "Asignación retirada. El trabajo vuelve a la cola del departamento.",
  accept: "Trabajo aceptado.",
  start: "Trabajo iniciado.",
  resolve: "Resolución registrada. La asignación ha terminado.",
  reopen: "Incidencia reabierta. Puedes volver a asignar el trabajo.",
  close: "Incidencia cerrada.",
};
export function taskName(item: Incident, task: Task) {
  return task === "priority" && item.priority ? "Cambiar prioridad" : tasks[task];
}

interface Fields {
  item: Incident;
  draft: Draft;
  patch: (fields: Partial<Draft>) => void;
}
function Target({ item, draft, patch }: Fields) {
  const actor = useActor();
  const base = "/departments/" + item.assignedDepartment!.id;
  const job = item.currentAssignment;
  const selection = {
    query: { eligible: true, active: true },
    value: draft.recipient,
    onChange: (recipient: string) => patch({ recipient }),
  };
  return (
    <Group>
      <Choices
        label="Destino"
        items={options({ technician: "Persona", team: "Equipo" })}
        value={draft.target}
        onChange={(target) => {
          if (target !== draft.target)
            patch({ target: target === "team" ? "team" : "technician", recipient: "" });
        }}
      />
      {draft.target === "team" ? (
        <SelectResource<Team>
          label="Equipo"
          key="teams"
          path={base + "/teams"}
          placeholder="Selecciona un equipo elegible"
          {...selection}
          describe={(t) => t.name + " · " + t.code}
          include={(t) => t.id !== job?.teamId}
          hint="Elige un equipo del que no formes parte. Una sola aceptación servirá para todo el equipo."
        />
      ) : (
        <SelectResource<Technician>
          label="Personal técnico"
          key="people"
          path={base + "/technicians"}
          placeholder="Selecciona una persona elegible"
          {...selection}
          identify={(t) => t.userId}
          describe={(t) => t.displayName + " · " + shortId(t.id)}
          include={(t) => t.id !== job?.departmentMembershipId && t.userId !== actor.id}
        />
      )}
    </Group>
  );
}

export function CaseEditor({
  item,
  task,
  allowed,
  done,
  cancel,
  refresh,
  refreshing,
}: {
  item: Incident;
  task: Task;
  allowed: boolean;
  done: (task: Task) => void;
  cancel: () => void;
  refresh: () => Promise<boolean>;
  refreshing: boolean;
}) {
  const { api } = useSession();
  const actor = useActor();
  const [base, setBase] = useState(item);
  const initial = emptyDraft(base);
  const [draft, set] = useState(initial);
  const patch = (fields: Partial<Draft>) => set({ ...draft, ...fields });
  const action = useAction();
  const [checked, markChecked] = useState(false);
  const guard = useUnsavedChanges(JSON.stringify(initial) !== JSON.stringify(draft));
  const replacement = task === "replace",
    distribute = task === "assign" || replacement;
  const simple = task === "accept" || task === "start";
  const resolution = task === "resolve";
  const critical = task === "close" || task === "withdraw";
  const changed = base.version !== item.version || base.currentAssignment?.id !== item.currentAssignment?.id;
  const blocked =
    action.error instanceof ApiError &&
    (action.error.denied || action.error.uncertain || action.error.conflict);
  const save = () =>
    guard.beforeSave(() =>
      action.run(async () => {
        if (changed || !allowed || blocked || refreshing) return;
        markChecked(false);
        const { path, method, body } = command(base, task, draft);
        if (distribute) {
          if (draft.target === "technician" && draft.recipient === actor.id)
            throw new Error("No puedes asignarte el trabajo.");
          if (
            draft.target === "team" &&
            (await inTeam(api, base.assignedDepartment!.id, draft.recipient, actor.id))
          )
            throw new Error("Formas parte del equipo. Elige otro destino para evitar una autoasignación.");
        }
        await api(path, { method, body });
        guard.saved();
        done(task);
      })
    );
  return (
    <Group>
      <Heading>{taskName(base, task)}</Heading>
      <Notice kind={critical || replacement || resolution ? "warning" : "info"}>
        {task === "accept" && base.currentAssignment?.teamId
          ? "Tu aceptación habilitará el trabajo y las fotografías para todo el equipo elegible."
          : explanations[task]}
      </Notice>
      {task === "priority" ? (
        <Select
          label="Nueva prioridad"
          placeholder="Selecciona una prioridad"
          value={draft.priority}
          items={options(priorities).filter((p) => p.value !== base.priority)}
          onChange={(priority) => patch({ priority })}
        />
      ) : null}
      {task === "refer" || task === "transfer" ? (
        <CatalogSelect
          kind="departments"
          label="Departamento de destino"
          placeholder="Selecciona un departamento activo"
          value={draft.department}
          onChange={(department) => patch({ department })}
        />
      ) : null}
      {task === "refer" ? (
        <CatalogSelect
          kind="categories"
          placeholder="Selecciona una categoría activa"
          value={draft.category}
          onChange={(category) => patch({ category })}
        />
      ) : null}
      {distribute ? <Target item={base} draft={draft} patch={patch} /> : null}
      {!simple ? (
        <Field
          label={resolution ? "Notas de resolución" : task === "priority" ? "Justificación" : "Motivo"}
          multiline
          limit={resolution ? 5000 : distribute ? 1000 : 2000}
          value={draft.notes}
          onChange={(notes) => patch({ notes })}
          hint="Mínimo 3 caracteres. No incluyas información personal."
        />
      ) : null}
      <Caption>
        Incidencia #{shortId(base.incidentId)} · Versión {base.version}
        {base.currentAssignment ? " · Trabajo #" + shortId(base.currentAssignment.id) : ""}
      </Caption>
      <Feedback action={action} />
      {changed || blocked || (!refreshing && !allowed) ? (
        <Notice
          kind="warning"
          action={
            <Row>
              <Button
                label="Comprobar estado"
                kind="secondary"
                busy={refreshing}
                onPress={async () => markChecked(await refresh())}
              />
              {!changed && checked && allowed && !refreshing && action.uncertain ? (
                <Button label="Revisar el borrador" onPress={action.clear} />
              ) : null}
              {changed && allowed && !refreshing ? (
                <Button
                  label="Revisar con la nueva versión"
                  onPress={() => {
                    setBase(item);
                    set({ ...emptyDraft(item), notes: draft.notes });
                    action.clear();
                  }}
                />
              ) : null}
            </Row>
          }
        >
          Última consulta · {statusLabels[item.status]}, versión {item.version}. Revisa la incidencia y el
          historial antes de tomar otra decisión.
        </Notice>
      ) : null}
      <Row>
        <Button
          label={
            critical
              ? taskName(base, task)
              : simple
                ? "Confirmar " + (task === "accept" ? "aceptación" : "inicio")
                : resolution
                  ? "Confirmar resolución"
                  : distribute
                    ? "Confirmar asignación"
                    : task === "priority"
                      ? "Guardar prioridad"
                      : task === "reopen"
                        ? "Confirmar reapertura"
                        : "Confirmar destino"
          }
          kind={critical ? "danger" : "primary"}
          busy={action.busy}
          disabled={changed || blocked || !allowed || refreshing}
          onPress={save}
        />
        <Button label="Cancelar" kind="quiet" disabled={action.busy} onPress={() => guard.discard(cancel)} />
      </Row>
    </Group>
  );
}
