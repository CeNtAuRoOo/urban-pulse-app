import { createContext, use, useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { usePathname } from "expo-router";
import { AppState } from "react-native";
import { useQueryClient } from "@tanstack/react-query";
import { ApiError, request, type Api, type RequestOptions } from "./http";
import { readSession, saveSession } from "./storage";
import { validCredential, type Credential } from "./credentials";
import { loadIdentity, scopeKey } from "./identity";
import type { Identity, TokenDTO } from "../types/api";
import { clearNavigation } from "./navigation";

type Stage = "restoring" | "guest" | "pending" | "active" | "unavailable";
interface SessionContextValue {
  stage: Stage;
  actor: Identity | null;
  epoch: number;
  notice: string;
  inform: (message: string, route?: string) => void;
  failure: unknown;
  accept: (token: TokenDTO) => Promise<void>;
  logout: (message?: string) => void;
  refresh: () => Promise<void>;
  api: Api;
}
const Context = createContext<SessionContextValue | null>(null);
const expired = "La sesión ya no es válida. Vuelve a iniciar sesión.";
export function SessionProvider({ children }: { children: ReactNode }) {
  const client = useQueryClient();
  const [actor, setActor] = useState<Identity | null>(null);
  const [epoch, setEpoch] = useState(0);
  const [stage, setStage] = useState<Stage>("restoring");
  const path = usePathname();
  const [banner, setBanner] = useState<{ message: string; route?: string }>();
  const shown = useRef<typeof banner>(undefined);
  const notice = banner && (!banner.route || banner.route === path) ? banner.message : "";
  const inform = useCallback(
    (message: string, route = path) => {
      setBanner(message ? { message, route } : undefined);
    },
    [path]
  );
  // Anuncia la escritura en su destino, incluso si se llega tras una sustitución de ruta.
  useEffect(() => {
    if (notice) shown.current = banner;
    else if (banner && shown.current === banner) setBanner(undefined);
  }, [banner, notice]);
  const [failure, setFailure] = useState<unknown>();
  const current = useRef<Credential | null>(null);
  const access = useRef("");
  const paused = useRef(false);
  const reading = useRef<AbortController | null>(null);
  const lifetime = useRef(new AbortController());
  // El servidor limita por operación. Mover el mapa o cambiar de filtro no renueva la cuota.
  const limits = useRef(new Map<string, ApiError>());
  const reset = useCallback(() => {
    paused.current = false;
    lifetime.current.abort();
    lifetime.current = new AbortController();
    limits.current.clear();
    client.clear();
    clearNavigation();
    setEpoch((n) => n + 1);
  }, [client]);
  const logout = useCallback(
    (message = "Has cerrado la sesión.") => {
      reading.current?.abort();
      current.current = null;
      access.current = "";
      reset();
      void saveSession(null);
      setActor(null);
      setStage("guest");
      setBanner({ message });
    },
    [reset]
  );
  const refresh = useCallback(async () => {
    const credential = current.current;
    if (!credential) return;
    if (credential.expiresAt <= Date.now()) {
      logout(expired);
      return;
    }
    reading.current?.abort();
    const check = new AbortController();
    reading.current = check;
    try {
      const next = await loadIdentity(
        (path, options) => request(path, options, credential.accessToken),
        check.signal
      );
      if (check.signal.aborted || current.current !== credential) return;
      const key = scopeKey(next);
      if (key !== access.current) {
        reset();
        access.current = key;
      }
      paused.current = false;
      setActor(next);
      setStage(next ? "active" : "pending");
      setFailure(undefined);
    } catch (error) {
      if (check.signal.aborted || current.current !== credential) return;
      if (error instanceof ApiError && error.status === 401) {
        logout(expired);
        return;
      }
      // Una interrupción al revalidar oculta la sesión sin desmontar sus formularios.
      // Solo se retoma con una identidad completa y el mismo ámbito. El resto se purga.
      if (access.current && error instanceof ApiError && error.temporary) {
        paused.current = true;
      } else {
        access.current = "";
        reset();
        setActor(null);
      }
      setFailure(error);
      setStage("unavailable");
    }
  }, [logout, reset]);
  useEffect(() => {
    let live = true;
    void readSession().then((credential) => {
      if (!live) return;
      if (!credential) {
        setStage("guest");
        return;
      }
      current.current = credential;
      void refresh();
    });
    return () => {
      live = false;
      reading.current?.abort();
    };
  }, [refresh]);
  const accept = useCallback(
    async (token: TokenDTO) => {
      const credential = { accessToken: token.accessToken, expiresAt: Date.now() + token.expiresIn * 1000 };
      if (
        token.tokenType !== "Bearer" ||
        !Number.isSafeInteger(token.expiresIn) ||
        !validCredential(credential)
      )
        throw new ApiError(200, "INVALID_RESPONSE");
      current.current = credential;
      setBanner(undefined);
      void saveSession(credential);
      await refresh();
    },
    [refresh]
  );
  useEffect(() => {
    const credential = current.current;
    if (!credential) return;
    const timeout = setTimeout(
      () => {
        if (credential === current.current) logout(expired);
      },
      Math.max(0, credential.expiresAt - Date.now())
    );
    const resume = async () => {
      await refresh();
      if (current.current === credential && !paused.current) void client.invalidateQueries();
    };
    const listener = AppState.addEventListener("change", (state) => {
      if (state === "active") void resume();
    });
    return () => {
      clearTimeout(timeout);
      listener.remove();
    };
  }, [client, epoch, stage, refresh, logout]);
  const api = useCallback(
    async <T,>(path: string, options?: RequestOptions) => {
      const snapshot = current.current;
      if (!snapshot || snapshot.expiresAt <= Date.now()) {
        logout(expired);
        throw new ApiError(401, "SESSION_EXPIRED");
      }
      if (paused.current) throw new Error("Vuelve a comprobar la sesión antes de continuar.");
      const endpoint = [options?.service ?? "business", options?.method ?? "GET", path].join(" ");
      const limit = limits.current.get(endpoint);
      if (limit && limit.retryAt > Date.now()) throw limit;
      if (limit) limits.current.delete(endpoint);
      const life = lifetime.current.signal;
      const controller = new AbortController();
      const abort = () => controller.abort();
      if (options?.signal?.aborted) abort();
      life.addEventListener("abort", abort, { once: true });
      options?.signal?.addEventListener("abort", abort, { once: true });
      try {
        const result = await request<T>(
          path,
          { ...options, signal: controller.signal },
          snapshot.accessToken
        );
        if (controller.signal.aborted || snapshot !== current.current)
          throw new Error("Se ha cancelado la consulta.");
        return result;
      } catch (error) {
        if (error instanceof ApiError && snapshot === current.current && !life.aborted) {
          if (error.status === 429 && error.retryAt > Date.now()) {
            limits.current.set(endpoint, error);
          } else if (error.status === 401) {
            // Un 401 de cambio de clave también puede indicar contraseña actual incorrecta.
            if (
              path === "/users/me/password-changes" ||
              options?.service === "audit" ||
              options?.service === "context"
            ) {
              await refresh();
              if (current.current === snapshot) {
                if (path === "/users/me/password-changes") throw new Error("Comprueba la contraseña actual.");
                throw new Error(
                  options?.service === "context"
                    ? "Contexto urbano no ha podido validar la sesión. El resto de la aplicación sigue disponible."
                    : "Auditoría no ha podido validar la sesión. El resto de la aplicación sigue disponible."
                );
              }
            } else logout(expired);
          } else if (error.status === 403 || error.status === 404) {
            void refresh();
            // Al retirar o sustituir trabajo puede desaparecer el acceso al padre sin cambiar la identidad.
            const parent = path.match(
              /^\/(?:reports|incidents|departments|users)\/[a-f0-9-]{36}(?=\/|$)/i
            )?.[0];
            if (parent && (path !== parent || (options?.method ?? "GET") !== "GET")) {
              void client.invalidateQueries({
                predicate: (q) => q.queryKey[1] === "business" && q.queryKey[2] === parent,
              });
            }
          }
        }
        throw error;
      } finally {
        life.removeEventListener("abort", abort);
        options?.signal?.removeEventListener("abort", abort);
      }
    },
    [client, refresh, logout]
  );
  return (
    <Context value={{ stage, actor, epoch, notice, inform, failure, accept, logout, refresh, api }}>
      {children}
    </Context>
  );
}
export function useSession() {
  const value = use(Context);
  if (!value) throw new Error("Falta el proveedor de sesión.");
  return value;
}
export function useActor() {
  const { actor } = useSession();
  if (!actor) throw new Error("Se requiere una cuenta verificada.");
  return actor;
}
