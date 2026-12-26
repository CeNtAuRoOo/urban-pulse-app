import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { Slot, SplashScreen } from "expo-router";
import { StatusBar } from "expo-status-bar";
import { useFonts } from "expo-font";
import { Manrope_500Medium } from "@expo-google-fonts/manrope/500Medium";
import { Manrope_600SemiBold } from "@expo-google-fonts/manrope/600SemiBold";
import { Manrope_700Bold } from "@expo-google-fonts/manrope/700Bold";
import { Manrope_800ExtraBold } from "@expo-google-fonts/manrope/800ExtraBold";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { SafeAreaProvider } from "react-native-safe-area-context";
import { SessionProvider } from "../services/session";
import { FormGuardProvider } from "./FormGuardProvider";
import type { FormGuard } from "../services/form-guard";
import { installBrowserNavigationGuard } from "../platform/navigation-guard";

void SplashScreen.preventAutoHideAsync();

export default function RootLayout() {
  // En Chrome los manejadores de popstate en window pueden ejecutarse en orden de alta.
  // El de Expo se instala en un efecto. Anticípate incluso si aún faltan fuentes o sesión.
  const activeGuardRef = useRef<FormGuard | null>(null);
  useLayoutEffect(() => installBrowserNavigationGuard(() => activeGuardRef.current), []);
  const [fonts, error] = useFonts({
    Manrope_500Medium,
    Manrope_600SemiBold,
    Manrope_700Bold,
    Manrope_800ExtraBold,
    Lucide: require("@react-native-vector-icons/lucide/fonts/Lucide.ttf"),
  });
  const [client] = useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: {
            retry: false,
            refetchOnWindowFocus: false,
            refetchOnReconnect: false,
            networkMode: "always",
            gcTime: 0,
          },
          mutations: { retry: false, networkMode: "always" },
        },
      })
  );
  useEffect(() => {
    if (fonts || error) void SplashScreen.hideAsync();
  }, [fonts, error]);
  if (!fonts && !error) return null;
  return (
    <SafeAreaProvider>
      <StatusBar style="dark" />
      <QueryClientProvider client={client}>
        <SessionProvider>
          <FormGuardProvider activeGuardRef={activeGuardRef}>
            <Slot />
          </FormGuardProvider>
        </SessionProvider>
      </QueryClientProvider>
    </SafeAreaProvider>
  );
}
