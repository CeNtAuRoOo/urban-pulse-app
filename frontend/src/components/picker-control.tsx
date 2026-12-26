import { Host, Picker } from "@expo/ui";
import { View } from "react-native";
import { layout } from "@/design/tokens";
import type { SelectProps } from "./forms";

export function PickerControl({ label, value, onChange, items, disabled }: SelectProps) {
  return (
    <View style={[layout.control, { justifyContent: "center", paddingHorizontal: 8 }]}>
      <Host matchContents={{ vertical: true }} colorScheme="light">
        <Picker accessibilityLabel={label} selectedValue={value} onValueChange={onChange} enabled={!disabled}>
          {items.map((item) => (
            <Picker.Item key={item.value} {...item} />
          ))}
        </Picker>
      </Host>
    </View>
  );
}
