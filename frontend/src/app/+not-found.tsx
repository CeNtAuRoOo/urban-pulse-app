import { View } from "react-native";
import { Brand, Empty, Nav } from "@/components/ui";
export default function Missing() {
  return (
    <View role="main" style={{ flex: 1, alignItems: "center", justifyContent: "center" }}>
      <Brand />
      <Empty level={1} title="Esta página no existe" hint="Comprueba el enlace o vuelve a tu bandeja.">
        <Nav href="/" label="Ir al inicio" kind="primary" />
      </Empty>
    </View>
  );
}
