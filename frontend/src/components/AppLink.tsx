import { Link, useRouter } from "expo-router";
import type { ComponentProps } from "react";
import { Pressable, type PressableProps } from "react-native";
import { useFormNavigation } from "../services/form-guard";

// Expo compone la prop style de asChild. Diferir el cálculo conserva el estado hover en web.
export function LinkSurface({
  appearance,
  onClick,
  ...props
}: ComponentProps<typeof Pressable> & {
  appearance: PressableProps["style"];
  onClick?: PressableProps["onPress"];
}) {
  return <Pressable {...props} onPress={onClick ?? props.onPress} style={appearance} />;
}

/** Keeps real links (including open-in-new-tab) while guarding current-screen navigation. */
export function AppLink({ onPress, ...props }: ComponentProps<typeof Link>) {
  const guard = useFormNavigation(),
    router = useRouter();
  return (
    <Link
      {...props}
      onPress={(event) => {
        onPress?.(event);
        if (event.defaultPrevented) return;
        if ("metaKey" in event && (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey)) return;
        if (props.target === "_blank" || !guard.changes.has()) return;
        event.preventDefault();
        guard.request(() => (props.replace ? router.replace(props.href) : router.push(props.href)));
      }}
    />
  );
}
