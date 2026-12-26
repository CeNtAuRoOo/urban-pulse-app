import { useId, useRef, useState, type ReactNode } from "react";
import { Pressable, StyleSheet, TextInput, View, type TextInputProps } from "react-native";
import { c, font, layout as l, round, space } from "@/design/tokens";
import { Button, Caption, Copy, Group, Icon, Row, type IconName } from "./ui";
import { PickerControl } from "./picker-control";
import { lengthOf } from "@/services/validation";

type Option = { value: string; label: string };
export function options(labels: Record<string, string>): Option[] {
  return Object.entries(labels).map(([value, label]) => ({ value, label }));
}
interface FieldProps extends Omit<TextInputProps, "onChange" | "onChangeText" | "value" | "style"> {
  label: string;
  value: string;
  onChange: (value: string) => void;
  hint?: string;
  error?: string;
  icon?: IconName;
  limit?: number;
}
export function Field({
  label,
  value,
  onChange,
  hint,
  error,
  icon,
  limit,
  secureTextEntry,
  multiline,
  ...props
}: FieldProps) {
  const [reveal, setReveal] = useState(false);
  const [focus, setFocus] = useState(false);
  const control = useRef<React.ComponentRef<typeof TextInput>>(null);
  const id = useId();
  const remaining = limit === undefined ? 0 : limit - lengthOf(value);
  return (
    <Group gap={6}>
      <View style={l.spread}>
        <Copy variant="label" color={c.ink} onPress={() => control.current?.focus()}>
          {label}
        </Copy>
        {limit ? (
          <Caption color={remaining < 0 ? c.red : c.muted} style={l.numeric}>
            {lengthOf(value)} / {limit}
          </Caption>
        ) : null}
      </View>
      <View
        style={[
          s.input,
          l.control,
          focus && s.focus,
          (!!error || remaining < 0) && s.invalid,
          props.editable === false && s.disabled,
        ]}
      >
        {icon ? <Icon name={icon} color={focus ? c.blue : c.muted} /> : null}
        <TextInput
          ref={control}
          nativeID={id}
          accessibilityLabel={label}
          accessibilityHint={error || hint}
          placeholderTextColor={c.hint}
          autoCapitalize="sentences"
          autoComplete="off"
          {...props}
          secureTextEntry={secureTextEntry && !reveal}
          multiline={multiline}
          value={value}
          onChangeText={onChange}
          onFocus={(e) => {
            setFocus(true);
            props.onFocus?.(e);
          }}
          onBlur={(e) => {
            setFocus(false);
            props.onBlur?.(e);
          }}
          style={[s.field, multiline && s.multiline]}
        />
        {secureTextEntry ? (
          <Button
            kind="quiet"
            label={(reveal ? "Ocultar " : "Mostrar ") + label.toLowerCase()}
            icon={reveal ? "eye-off" : "eye"}
            onlyIcon
            onPress={() => setReveal(!reveal)}
            style={{ marginRight: -9 }}
          />
        ) : null}
      </View>
      {error ? (
        <Caption role="alert" color={c.red}>
          {error}
        </Caption>
      ) : hint ? (
        <Caption>{hint}</Caption>
      ) : null}
    </Group>
  );
}
export function EmailField(props: Partial<FieldProps> & Pick<FieldProps, "value" | "onChange">) {
  return (
    <Field
      label="Correo electrónico"
      icon="mail"
      placeholder="nombre@ejemplo.es"
      inputMode="email"
      autoComplete="email"
      autoCapitalize="none"
      autoCorrect={false}
      spellCheck={false}
      {...props}
    />
  );
}
export function PasswordField({
  isNew,
  ...props
}: Partial<FieldProps> & Pick<FieldProps, "value" | "onChange"> & { isNew?: boolean }) {
  return (
    <Field
      label="Contraseña"
      icon="lock-keyhole"
      secureTextEntry
      autoComplete={isNew ? "new-password" : "current-password"}
      autoCorrect={false}
      autoCapitalize="none"
      spellCheck={false}
      hint={isNew ? "Al menos 8 caracteres y hasta 72 bytes." : undefined}
      {...props}
    />
  );
}
export interface SelectProps {
  label: string;
  value: string;
  onChange: (value: string) => void;
  items: Option[];
  placeholder?: string;
  disabled?: boolean;
  hint?: string;
}
export function Select({ placeholder, items, hint, ...props }: SelectProps) {
  const all = placeholder !== undefined ? [{ value: "", label: placeholder }, ...items] : items;
  return (
    <Group gap={6}>
      <Copy variant="label" color={c.ink}>
        {props.label}
      </Copy>
      <PickerControl {...props} items={all} />
      {hint ? <Caption>{hint}</Caption> : null}
    </Group>
  );
}
export function Choices({
  label,
  value,
  items,
  onChange,
}: {
  label: string;
  value: string;
  items: Option[];
  onChange: (value: string) => void;
}) {
  return (
    <Row style={{ gap: 6 }}>
      {items.map((item) => {
        const active = item.value === value;
        return (
          <Pressable
            key={item.value}
            role="button"
            accessibilityLabel={label + " · " + item.label}
            accessibilityState={{ selected: active }}
            onPress={() => onChange(item.value)}
            style={({ pressed }) => [s.choice, active && s.active, pressed && { opacity: 0.72 }]}
          >
            <Copy variant="label" color={active ? c.blueDark : c.muted}>
              {item.label}
            </Copy>
          </Pressable>
        );
      })}
    </Row>
  );
}
export function Columns({ children }: { children: ReactNode }) {
  return <View style={s.columns}>{children}</View>;
}
export function Cell({ children, basis = 210 }: { children: ReactNode; basis?: number }) {
  return (
    <View style={{ flexBasis: basis, flexGrow: 1, flexShrink: 1, minWidth: 0, gap: space.sm }}>
      {children}
    </View>
  );
}
const s = StyleSheet.create({
  input: { alignItems: "center", flexDirection: "row", paddingHorizontal: 13, gap: 10 },
  field: {
    fontFamily: font.body,
    fontSize: 16,
    color: c.ink,
    flex: 1,
    minWidth: 0,
    paddingVertical: 11,
    minHeight: 46,
  },
  multiline: { minHeight: 108, lineHeight: 24, textAlignVertical: "top" },
  focus: { borderColor: c.blue, boxShadow: "0 0 0 2px #BCD1FF" },
  invalid: { borderColor: c.red },
  disabled: { backgroundColor: c.wash },
  columns: { flexDirection: "row", gap: space.base, flexWrap: "wrap", alignItems: "flex-start" },
  choice: {
    borderRadius: round.control,
    paddingHorizontal: 13,
    paddingVertical: 11,
    minHeight: 44,
    borderColor: c.line,
    borderWidth: 1,
    alignItems: "center",
    justifyContent: "center",
    backgroundColor: c.paper,
    maxWidth: "100%",
  },
  active: { backgroundColor: c.blueWash, borderColor: c.blue },
});
