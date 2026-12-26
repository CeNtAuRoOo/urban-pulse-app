import { type PropsWithChildren, useEffect, useState } from "react";
import { KeyboardAvoidingView, ScrollView, StyleSheet, View } from "react-native";
import { useSafeAreaInsets } from "react-native-safe-area-context";
import { Image } from "expo-image";
import { Redirect } from "expo-router";
import type { TokenDTO } from "@/types/api";
import { ApiError, request } from "@/services/http";
import { useAction } from "@/services/hooks";
import { useSession } from "@/services/session";
import { useFormNavigation } from "@/services/form-guard";
import { displayName, emailAddress, password } from "@/services/validation";
import { Brand, Button, Copy, Group, Heading, Loading, Nav, Notice, PrivateView, Row } from "@/components/ui";
import { Failure, Feedback } from "@/components/data";
import { EmailField, Field, PasswordField } from "@/components/forms";
import { c, layout as l, round, useSize } from "@/design/tokens";
import { PasswordForm } from "./password";

function AccessFrame({
  children,
  title,
  description,
}: PropsWithChildren<{ title: string; description: string }>) {
  const { width, height, compact } = useSize();
  const split = width >= 860;
  useEffect(() => {
    if (process.env.EXPO_OS === "web") document.title = title + " · UrbanPulse";
  }, [title]);
  const { top, bottom, left, right } = useSafeAreaInsets();
  return (
    <KeyboardAvoidingView
      role="main"
      style={[s.root, { paddingTop: top, paddingBottom: bottom, paddingLeft: left, paddingRight: right }]}
      behavior={process.env.EXPO_OS === "ios" ? "padding" : undefined}
    >
      {split ? (
        <View style={[s.poster, { width: width > 1380 ? "51%" : "48%" }]}>
          <Image
            source={require("../../../assets/images/malaga.webp")}
            style={s.art}
            contentFit="cover"
            contentPosition="center"
            priority="high"
            accessible={false}
            accessibilityLabel=""
          />
        </View>
      ) : null}
      <ScrollView
        style={l.fill}
        keyboardShouldPersistTaps="handled"
        automaticallyAdjustKeyboardInsets
        contentContainerStyle={[
          s.scroll,
          { paddingHorizontal: split ? 42 : compact ? 22 : 54, paddingVertical: split ? 42 : 24 },
        ]}
      >
        <Group gap={compact ? 24 : 32} style={{ width: "100%", maxWidth: 420 }}>
          <Brand size={compact ? 34 : 39} />
          {!split && height > 590 ? (
            <Image
              source={require("../../../assets/images/malaga.webp")}
              style={[s.art, { height: compact ? Math.min(height * 0.19, 172) : 205, flex: undefined }]}
              contentFit="cover"
              contentPosition={{ top: "48%" }}
              priority="high"
              accessible={false}
              accessibilityLabel=""
            />
          ) : null}
          <Group gap={9}>
            <Heading level={1}>{title}</Heading>
            <Copy color={c.muted}>{description}</Copy>
          </Group>
          {children}
        </Group>
      </ScrollView>
    </KeyboardAvoidingView>
  );
}
function SignIn({ register = false }: { register?: boolean }) {
  const { notice, accept } = useSession();
  const [name, setName] = useState(""),
    [email, setEmail] = useState(""),
    [secret, setSecret] = useState("");
  const action = useAction();
  const submit = () => {
    // Intro en el teclado y el botón deben respetar el mismo bloqueo de una alta incierta.
    if (register && action.uncertain) return;
    return action.run(async () => {
      const body = {
        email: emailAddress(email),
        password: register ? password(secret) : secret,
        ...(register ? { displayName: displayName(name) } : {}),
      };
      if (!secret) throw new Error("Escribe tu contraseña.");
      try {
        const response = await request<TokenDTO>(register ? "/auth/register" : "/auth/login", {
          method: "POST",
          body,
        });
        await accept(response.data);
      } catch (error) {
        if (error instanceof ApiError && error.status === 401)
          throw new Error("El correo o la contraseña no son correctos. Revisa ambos campos.");
        throw error;
      }
    });
  };
  return (
    <AccessFrame
      title={register ? "Crea tu cuenta" : "Inicia sesión"}
      description={
        register
          ? "Te enviaremos un código para verificar tu correo."
          : "Comunica un problema en tu barrio y sigue la respuesta del Ayuntamiento."
      }
    >
      <Group gap={19}>
        {notice && !register && !action.error ? <Notice kind="info">{notice}</Notice> : null}
        {register ? (
          <Field
            icon="user-round"
            label="Nombre visible"
            value={name}
            onChange={setName}
            placeholder="Tu nombre"
            autoComplete="name"
            autoCapitalize="words"
            limit={120}
          />
        ) : null}
        <EmailField value={email} onChange={setEmail} />
        <PasswordField
          value={secret}
          onChange={setSecret}
          isNew={register}
          placeholder={register ? "Elige una contraseña" : "Tu contraseña"}
          returnKeyType="go"
          onSubmitEditing={submit}
        />
        <Feedback action={action} />
        {register && action.uncertain ? (
          <Notice kind="warning">
            Comprueba tu correo e intenta iniciar sesión antes de solicitar otra alta.
          </Notice>
        ) : null}
        <Button
          label={register ? "Crear cuenta" : "Entrar"}
          end="arrow-right"
          busy={action.busy}
          disabled={action.waiting || (register && action.uncertain)}
          onPress={submit}
          style={{ minHeight: 52, marginTop: 5 }}
        />
      </Group>
      <View style={[l.divider, { paddingTop: 12 }]}>
        <Row style={{ justifyContent: "center", gap: 5 }}>
          <Copy color={c.muted}>{register ? "¿Ya tienes una cuenta?" : "¿Aún no tienes cuenta?"}</Copy>
          <Nav
            label={register ? "Inicia sesión" : "Regístrate"}
            kind="quiet"
            href={register ? "/login" : "/register"}
          />
        </Row>
      </View>
    </AccessFrame>
  );
}
function Verify() {
  const { api, refresh, logout } = useSession();
  const [code, setCode] = useState("");
  const [change, setChange] = useState(false);
  const action = useAction(refresh);
  const submit = () =>
    action.run(async () => {
      if (!/^\d{8}$/.test(code.trim())) throw new Error("Introduce los 8 dígitos del correo.");
      await api("/auth/email-verifications/confirm", { method: "POST", body: { code: code.trim() } });
      await refresh();
    });
  const delivery = useAction();
  const resend = () =>
    delivery.run(async () => {
      const response = await api("/auth/email-verifications/resend", { method: "POST" });
      if (response.status === 204) {
        await refresh();
        return;
      }
      setCode("");
      if (!action.waiting) action.clear();
      delivery.setSuccess("Reenvío solicitado. Comprueba el correo y usa el código más reciente.");
    });
  const expired = [action.error, delivery.error].some(
    (reason) => reason instanceof ApiError && reason.status === 410
  );
  return (
    <AccessFrame
      title={change ? "Cambia tu contraseña" : "Verifica tu correo"}
      description={
        change
          ? "Al guardar tendrás que iniciar sesión de nuevo."
          : "Introduce el código de 8 dígitos que has solicitado. Caduca en 10 minutos y tienes 24 horas para verificar tu cuenta."
      }
    >
      {change ? (
        <PasswordForm />
      ) : (
        <Group>
          <Field
            label="Código de verificación"
            placeholder="00000000"
            icon="mail-check"
            inputMode="numeric"
            autoComplete="one-time-code"
            onSubmitEditing={delivery.busy || expired ? undefined : submit}
            autoCapitalize="none"
            spellCheck={false}
            value={code}
            onChange={setCode}
          />
          <Feedback action={action} />
          <Feedback action={delivery} />
          {expired ? (
            <Button
              label="Volver al acceso"
              onPress={() => logout("Tu cuenta pendiente ha caducado. Regístrate de nuevo.")}
            />
          ) : (
            <>
              <Button
                label="Verificar correo"
                busy={action.busy}
                disabled={delivery.busy || action.waiting}
                onPress={submit}
              />
              <Button
                label="Solicitar otro código"
                disabled={action.busy || delivery.waiting}
                busy={delivery.busy}
                kind="secondary"
                onPress={resend}
              />
            </>
          )}
        </Group>
      )}
      <Row style={{ justifyContent: "space-between" }}>
        <Button label="Cerrar sesión" icon="log-out" kind="quiet" onPress={() => logout()} />
        <Button
          label={change ? "Verificar correo" : "Cambiar contraseña"}
          kind="quiet"
          onPress={() => setChange(!change)}
        />
      </Row>
    </AccessFrame>
  );
}
export function SessionGate({ children, register }: PropsWithChildren<{ register?: boolean }>) {
  const { stage, actor, refresh, logout, failure } = useSession();
  const guard = useFormNavigation();
  if (stage === "restoring")
    return (
      <View style={s.center}>
        <Brand />
        <Loading label="Comprobando la sesión…" />
      </View>
    );
  if (stage === "pending") return <Verify />;
  if (stage === "guest") return <SignIn register={register} />;
  const paused = stage === "unavailable";
  return (
    <>
      {paused ? (
        <AccessFrame
          title="Acceso en pausa"
          description="No hemos podido comprobar tus permisos. Tus datos permanecen ocultos."
        >
          <Failure error={failure} retry={refresh} />
          <Button label="Cerrar sesión" kind="secondary" onPress={() => guard.request(() => logout())} />
        </AccessFrame>
      ) : null}
      {actor ? (
        <PrivateView hidden={paused} style={l.fill}>
          {children}
        </PrivateView>
      ) : null}
    </>
  );
}
export function Login() {
  return (
    <SessionGate>
      <Redirect href="/" />
    </SessionGate>
  );
}
export function Register() {
  return (
    <SessionGate register>
      <Redirect href="/" />
    </SessionGate>
  );
}

const s = StyleSheet.create({
  root: { flex: 1, flexDirection: "row", backgroundColor: c.paper },
  poster: { padding: 20, paddingRight: 0 },
  art: { borderRadius: round.large, flex: 1, width: "100%", backgroundColor: c.blueWash },
  scroll: { alignItems: "center", justifyContent: "center", flexGrow: 1 },
  center: { flex: 1, alignItems: "center", justifyContent: "center", gap: 24 },
});
