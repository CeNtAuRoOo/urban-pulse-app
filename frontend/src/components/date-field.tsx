import { Field } from "./forms";
export interface DateProps {
  label: string;
  value: string;
  onChange: (value: string) => void;
}
export function DateField(props: DateProps) {
  return (
    <Field {...props} placeholder="AAAA-MM-DD" autoCorrect={false} autoCapitalize="none" inputMode="text" />
  );
}
