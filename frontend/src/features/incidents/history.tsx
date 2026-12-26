import { useState } from "react";
import { useActor, useSession } from "@/services/session";
import { useUnsavedChanges } from "@/services/form-guard";
import { useAction } from "@/services/hooks";
import { ApiError } from "@/services/http";
import { priorities, statusLabels, shortId, when } from "@/services/format";
import type { Assignment, Comment, PriorityDecision, Referral, StatusChange } from "@/types/operations";
import { Archive } from "@/components/timeline";
import {
  Badge,
  Button,
  Caption,
  ConfirmationDialog,
  Copy,
  Group,
  Heading,
  Notice,
  Row,
} from "@/components/ui";
import { Feedback } from "@/components/data";
import { Choices, Field } from "@/components/forms";
import { Photos } from "@/components/Photos";
import { commentBody } from "./commands";

type HistoryProps = { path: string };
export function PriorityHistory({ path }: HistoryProps) {
  return (
    <Archive<PriorityDecision>
      path={path + "/priority-decisions"}
      title="Decisiones de prioridad"
      icon="flag"
      empty="Sin decisiones de prioridad"
      summary={(p) => ({
        title: "Prioridad " + priorities[p.priority].toLowerCase(),
        date: p.decidedAt,
        content: <Copy selectable>{p.justification}</Copy>,
      })}
      detail={(p) => (
        <>
          <Copy selectable>{p.justification}</Copy>
          <Copy>
            {p.decidedBy.displayName} · {p.source === "MANUAL" ? "Manual" : "Asistida"}
          </Copy>
          <Caption selectable>Responsable · {p.decidedBy.id}</Caption>
          <Caption selectable>
            {p.departmentId ? "Departamento en esa fecha · " + p.departmentId : "Decisión central"}
          </Caption>
        </>
      )}
    />
  );
}
export function ReferralHistory({ path }: HistoryProps) {
  return (
    <Archive<Referral>
      path={path + "/department-referrals"}
      title="Derivaciones y transferencias"
      icon="send"
      empty="Sin derivaciones"
      summary={(r) => ({
        title: (r.fromDepartment ? r.fromDepartment.name + " → " : "Derivación a ") + r.toDepartment.name,
        date: r.referredAt,
        content: <Copy selectable>{r.reason}</Copy>,
      })}
      detail={(r) => (
        <>
          <Copy selectable>{r.reason}</Copy>
          <Copy>{r.referredBy.displayName}</Copy>
          <Caption selectable>Responsable · {r.referredBy.id}</Caption>
          {r.fromDepartment ? <Caption selectable>Origen · {r.fromDepartment.id}</Caption> : null}
          <Caption selectable>Destino · {r.toDepartment.id}</Caption>
          {r.previousCategoryId ? (
            <Caption selectable>Categoría anterior · {r.previousCategoryId}</Caption>
          ) : null}
          <Caption selectable>Categoría de destino · {r.categoryId}</Caption>
        </>
      )}
    />
  );
}
export function StateHistory({ path }: HistoryProps) {
  return (
    <Archive<StatusChange>
      path={path + "/status-changes"}
      title="Cambios de estado"
      icon="history"
      empty="Sin cambios de estado visibles"
      summary={(s) => ({
        title: statusLabels[s.fromStatus] + " → " + statusLabels[s.toStatus],
        date: s.changedAt,
        content:
          s.reason || s.resolutionNotes ? <Copy selectable>{s.reason || s.resolutionNotes}</Copy> : undefined,
      })}
      detail={(s) => (
        <>
          {s.reason ? <Copy selectable>{s.reason}</Copy> : null}
          {s.resolutionNotes ? (
            <Group gap={5}>
              <Caption>Notas de resolución</Caption>
              <Copy selectable>{s.resolutionNotes}</Copy>
            </Group>
          ) : null}
          <Caption selectable>Responsable · {s.changedByUserId}</Caption>
          {s.assignmentId ? <Caption selectable>Asignación · {s.assignmentId}</Caption> : null}
        </>
      )}
    />
  );
}
const outcomes = { RESOLVED: "Resuelta", WITHDRAWN: "Retirada", REASSIGNED: "Sustituida" };
export function AssignmentHistory({
  path,
  current,
  showActive,
}: {
  path: string;
  current?: string;
  showActive: () => void;
}) {
  const [past, choose] = useState<Assignment>();
  if (past)
    return (
      <Group>
        <Row>
          <Button
            label="Volver a asignaciones"
            kind="quiet"
            icon="arrow-left"
            onPress={() => choose(undefined)}
          />
        </Row>
        <Caption>
          Trabajo #{shortId(past.id)} · {when(past.assignedAt)}
        </Caption>
        <Photos
          path={path + "/assignments/" + past.id + "/attachments"}
          upload={false}
          canRemove={() => false}
          title="Fotografías del trabajo anterior"
        />
      </Group>
    );
  return (
    <Archive<Assignment>
      path={path + "/assignments"}
      title="Asignaciones"
      icon="hard-hat"
      empty="Sin asignaciones visibles"
      summary={(a) => ({
        title: (a.teamId ? "Equipo" : "Individual") + " · #" + shortId(a.id),
        date: a.assignedAt,
        content: (
          <Group gap={9}>
            <Row>
              <Badge kind={a.endedAt ? "neutral" : "info"}>
                {a.outcome ? outcomes[a.outcome] : a.acceptedAt ? "Aceptada" : "Por aceptar"}
              </Badge>
            </Row>
            <Copy selectable>{a.reason}</Copy>
            <Row>
              <Button
                label="Ver fotografías"
                icon="images"
                kind="secondary"
                onPress={() => (a.id === current ? showActive() : choose(a))}
              />
            </Row>
          </Group>
        ),
      })}
      detail={(a) => (
        <>
          <Copy selectable>{a.reason}</Copy>
          <Caption selectable>Departamento · {a.departmentId}</Caption>
          <Caption selectable>
            {a.teamId ? "Equipo · " + a.teamId : "Pertenencia técnica · " + a.departmentMembershipId}
          </Caption>
          <Caption selectable>Asignada por · {a.assignedBy}</Caption>
          {a.acceptedAt ? (
            <Caption selectable>
              Aceptación · {when(a.acceptedAt)} · {a.acceptedBy}
            </Caption>
          ) : null}
          {a.endedAt ? (
            <Group gap={7}>
              <Heading level={3}>{a.outcome ? outcomes[a.outcome] : "Finalizada"}</Heading>
              <Caption selectable>
                {when(a.endedAt)} · {a.endedBy}
              </Caption>
              {a.endReason ? <Copy selectable>{a.endReason}</Copy> : null}
            </Group>
          ) : null}
        </>
      )}
    />
  );
}

export function Comments({
  path,
  closed,
  canPublish,
}: HistoryProps & { closed: boolean; canPublish: boolean }) {
  const actor = useActor();
  const { api } = useSession();
  const [revision, update] = useState(0);
  const [text, set] = useState("");
  const [visibility, choose] = useState<Comment["visibility"]>("INTERNAL");
  const [confirm, show] = useState(false);
  const guard = useUnsavedChanges(!!text);
  const action = useAction();
  const url = path + "/comments";
  const publish = canPublish && visibility === "PUBLIC";
  const blocked =
    action.error instanceof ApiError &&
    (action.error.uncertain || action.error.denied || action.error.conflict);
  const send = (verified = false) =>
    action.run(async () => {
      const body = commentBody(text, publish ? "PUBLIC" : "INTERNAL");
      if (publish && !verified) {
        show(true);
        return;
      }
      show(false);
      const created = await api<Comment>(url, { method: "POST", body });
      guard.saved();
      set("");
      choose("INTERNAL");
      update((n) => n + 1);
      action.setSuccess(
        (publish ? "Comunicado publicado" : "Comentario interno añadido") +
          " · " +
          when(created.data.createdAt) +
          ". Los comentarios se ordenan del más antiguo al más reciente."
      );
    });
  return (
    <Group gap={20}>
      {!closed ? (
        <Group gap={12}>
          <Heading>Añadir comentario</Heading>
          {canPublish ? (
            <Choices
              label="Visibilidad"
              value={visibility}
              onChange={(v) => choose(v === "PUBLIC" ? "PUBLIC" : "INTERNAL")}
              items={[
                { value: "INTERNAL", label: "Interno" },
                { value: "PUBLIC", label: "Público" },
              ]}
            />
          ) : null}
          <Caption>
            {publish
              ? "Lo verán los titulares de reportes validados según la fecha de asociación. No incluyas datos personales."
              : "Solo visible para el personal con acceso al expediente."}
          </Caption>
          <Field
            label="Comentario"
            value={text}
            onChange={set}
            limit={4000}
            multiline
            hint="Una sola línea. Los comentarios se conservan tal como se publican."
          />
          <Feedback action={action} />
          {blocked ? (
            <Notice kind="warning">
              Revisa los comentarios y actualiza la incidencia antes de decidir si debes volver a enviar el
              texto.
            </Notice>
          ) : null}
          <Row>
            <Button
              label={publish ? "Publicar comunicado" : "Añadir comentario interno"}
              icon="send"
              disabled={blocked}
              busy={action.busy}
              onPress={() => send()}
            />
          </Row>
          <ConfirmationDialog
            title="¿Publicar el comunicado?"
            visible={confirm}
            confirmLabel="Publicar"
            message="Será visible desde los reportes validados correspondientes. Solo podrás corregirlo añadiendo un nuevo comentario."
            onCancel={() => show(false)}
            onConfirm={() => send(true)}
          />
        </Group>
      ) : (
        <Caption>La incidencia está cerrada. Los comentarios son de solo lectura.</Caption>
      )}
      <Archive<Comment>
        key={revision}
        title="Comentarios"
        path={url}
        icon="message-circle"
        empty="Aún no hay comentarios"
        summary={(comment) => ({
          title:
            (comment.visibility === "PUBLIC" ? "Comunicado público" : "Interno") +
            (actor.id === comment.authorId ? " · Tú" : ""),
          date: comment.createdAt,
          content: <Copy selectable>{comment.body}</Copy>,
        })}
        detail={(comment) => (
          <>
            <Copy selectable>{comment.body}</Copy>
            <Caption selectable>Autor · {comment.authorId}</Caption>
          </>
        )}
      />
    </Group>
  );
}
