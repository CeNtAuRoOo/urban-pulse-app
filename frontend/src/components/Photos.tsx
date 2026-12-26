import { useEffect, useRef, useState } from "react";
import { View } from "react-native";
import { Image } from "expo-image";
import * as DocumentPicker from "expo-document-picker";
import { imageUrl, pickerTemporaryFile, releaseImage, saveImage } from "@/platform/files";
import { ApiError } from "@/services/http";
import { useAction, useResource } from "@/services/hooks";
import { useSession } from "@/services/session";
import { useUnsavedChanges } from "@/services/form-guard";
import { when } from "@/services/format";
import { photoBody, photoFile, photoLimit, photoName } from "@/services/photo";
import type { TemporaryFile } from "@/services/temporary-file";
import type { Evidence } from "@/types/operations";
import { c, layout as l } from "@/design/tokens";
import { Button, Caption, ConfirmationDialog, Copy, Dialog, Group, Heading, Notice, Row } from "./ui";
import { Field } from "./forms";
import { Data, Feedback, Refresh } from "./data";
import { Column, Line, Lines } from "./lines";

type Draft = { asset: DocumentPicker.DocumentPickerAsset; file: TemporaryFile };
function Uploader({ path, refresh }: { path: string; refresh: () => void }) {
  const { api } = useSession();
  const action = useAction();
  const [image, setImage] = useState<Draft>();
  const [description, setDescription] = useState("");
  const guard = useUnsavedChanges(!!image);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  useEffect(
    () => () => {
      void image?.file.dispose();
    },
    [image]
  );
  function clear() {
    guard.saved();
    setDescription("");
    setImage(undefined);
    action.clear();
  }
  const pick = () =>
    action.run(async () => {
      const result = await DocumentPicker.getDocumentAsync({
        type: ["image/jpeg", "image/png"],
        multiple: false,
        copyToCacheDirectory: true,
        base64: false,
      });
      if (result.canceled || !result.assets.length) return;
      const asset = result.assets[0];
      const file = pickerTemporaryFile(asset.uri);
      if (!mounted.current) {
        await file.dispose();
        return;
      }
      try {
        photoFile(asset);
      } catch (error) {
        await file.dispose();
        throw error;
      }
      setImage({ file, asset });
      setDescription("");
    });
  const uncertain = action.error instanceof ApiError && action.error.uncertain;
  const upload = () =>
    action.run(async () => {
      if (!image) return;
      try {
        await image.file.use(() => api(path, { method: "POST", body: photoBody(image.asset, description) }));
        clear();
        action.setSuccess("Fotografía añadida.");
        refresh();
      } catch (error) {
        if (error instanceof ApiError && (error.conflict || error.uncertain || error.denied)) refresh();
        throw error;
      }
    });
  return (
    <Group gap={11}>
      <Caption>
        JPEG o PNG de hasta 10 MiB. Evita rostros identificables, matrículas y datos personales.
      </Caption>
      {image ? (
        <Group gap={11}>
          <Image
            source={{ uri: image.asset.uri }}
            contentFit="contain"
            cachePolicy="none"
            style={{ width: "100%", height: 185, backgroundColor: c.wash, borderRadius: 12 }}
            accessibilityLabel="Vista previa de la fotografía elegida"
          />
          <Caption>{image.asset.name}</Caption>
          <Field
            label="Descripción de la foto (opcional)"
            limit={300}
            value={description}
            onChange={setDescription}
          />
          <Row>
            <Button
              label="Subir fotografía"
              icon="upload"
              busy={action.busy}
              disabled={uncertain}
              onPress={upload}
            />
            <Button label="Quitar selección" kind="quiet" disabled={action.busy} onPress={clear} />
          </Row>
        </Group>
      ) : (
        <Row>
          <Button
            kind="secondary"
            label="Elegir fotografía"
            icon="image-plus"
            busy={action.busy}
            onPress={pick}
          />
        </Row>
      )}
      <Feedback action={action} />
      {uncertain ? (
        <Notice kind="warning">
          Revisa la lista actualizada. Si falta la fotografía, quita la selección y vuelve a elegirla cuando
          hayas comprobado el resultado.
        </Notice>
      ) : null}
    </Group>
  );
}
function PhotoPreview({ photo, path }: { photo: Evidence; path: string }) {
  const { api } = useSession();
  const [uri, set] = useState("");
  const [failure, fail] = useState(false);
  const [revision, retry] = useState(0);
  const action = useAction();
  const download = () =>
    action.run(async () => {
      const fresh = await api<Blob>(path, { responseType: "blob" });
      const ext = fresh.data.type === "image/png" ? "png" : "jpg";
      await saveImage(fresh.data, "urbanpulse-" + photo.id + "." + ext);
    });
  useEffect(() => {
    const controller = new AbortController();
    let local: string | undefined;
    void api<Blob>(path, { responseType: "blob", signal: controller.signal })
      .then((response) => imageUrl(response.data))
      .then((value) => {
        if (controller.signal.aborted) releaseImage(value);
        else {
          local = value;
          set(value);
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) fail(true);
      });
    return () => {
      controller.abort();
      if (local) releaseImage(local);
    };
  }, [api, path, revision]);
  return (
    <Group gap={12}>
      {failure ? (
        <Notice
          kind="warning"
          action={
            <Row>
              <Button
                label="Reintentar"
                kind="secondary"
                onPress={() => {
                  fail(false);
                  retry((i) => i + 1);
                }}
              />
            </Row>
          }
        >
          No se ha podido abrir la fotografía. Comprueba el acceso y la conexión.
        </Notice>
      ) : uri ? (
        <Image
          source={{ uri }}
          accessibilityLabel={photo.description || "Fotografía del expediente"}
          cachePolicy="none"
          contentFit="contain"
          onError={() => fail(true)}
          style={{ width: "100%", height: 278, borderRadius: 10, backgroundColor: c.wash }}
        />
      ) : (
        <Caption>Cargando fotografía…</Caption>
      )}
      <Copy selectable>{photo.description || photoName(photo)}</Copy>
      <Caption selectable>
        {photo.contentType} · {Math.ceil(photo.sizeBytes / 1024)} KiB · {when(photo.createdAt)}
      </Caption>
      {photo.uploadedBy ? <Caption selectable>Autor · {photo.uploadedBy}</Caption> : null}
      <Feedback action={action} />
      <Button
        label={process.env.EXPO_OS === "web" ? "Descargar imagen" : "Compartir imagen"}
        icon={process.env.EXPO_OS === "web" ? "download" : "share"}
        kind="secondary"
        onPress={download}
        busy={action.busy}
      />
    </Group>
  );
}
export function Photos({
  path,
  upload,
  canRemove,
  title = "Fotografías",
}: {
  path: string;
  upload: boolean;
  canRemove: (photo: Evidence) => boolean;
  title?: string;
}) {
  const { api } = useSession();
  const list = useResource<Evidence[]>(path);
  const [id, choose] = useState("");
  const [pending, confirm] = useState("");
  const item = useResource<Evidence>(id ? path + "/" + id : null);
  const action = useAction();
  const remove = () =>
    action.run(async () => {
      if (!pending) return;
      confirm("");
      try {
        await api(path + "/" + pending, { method: "DELETE" });
        action.setSuccess("Fotografía retirada.");
      } finally {
        list.reload();
      }
    });
  return (
    <Group gap={14}>
      <View style={l.spread}>
        <Heading>{title}</Heading>
        <Refresh {...list} />
      </View>
      <Feedback action={action} />
      <Data resource={list}>
        {(rows) => (
          <Group gap={14}>
            <Caption>
              {rows.length} de {photoLimit} fotografías activas
            </Caption>
            {rows.length ? (
              <Lines>
                {rows.map((photo) => (
                  <Line key={photo.id} label={"Abrir " + photoName(photo)} onPress={() => choose(photo.id)}>
                    <Column>
                      <Copy variant="label">{photoName(photo)}</Copy>
                      {photo.description ? <Caption numberOfLines={2}>{photo.description}</Caption> : null}
                      <Caption>{when(photo.createdAt)}</Caption>
                    </Column>
                  </Line>
                ))}
              </Lines>
            ) : null}
            {upload && rows.length < photoLimit ? <Uploader path={path} refresh={list.reload} /> : null}
            {upload && rows.length >= photoLimit ? (
              <Caption>Has alcanzado el límite de fotografías.</Caption>
            ) : null}
          </Group>
        )}
      </Data>
      <Dialog title="Fotografía" visible={!!id} onCancel={() => choose("")}>
        <Data resource={item}>
          {(photo) => (
            <Group>
              <PhotoPreview photo={photo} path={path + "/" + photo.id + "/content"} />
              {canRemove(photo) ? (
                <Button
                  label="Retirar fotografía"
                  kind="secondary"
                  icon="trash-2"
                  onPress={() => {
                    choose("");
                    confirm(photo.id);
                  }}
                />
              ) : null}
            </Group>
          )}
        </Data>
      </Dialog>
      <ConfirmationDialog
        visible={!!pending}
        danger
        title="¿Retirar la fotografía?"
        message="Dejará de estar disponible para todas las personas. Esta acción no se puede deshacer desde la aplicación."
        confirmLabel="Retirar"
        onCancel={() => confirm("")}
        onConfirm={remove}
      />
    </Group>
  );
}
