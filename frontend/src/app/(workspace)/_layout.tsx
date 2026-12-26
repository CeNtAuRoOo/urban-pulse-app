import { SessionGate } from "@/features/identity/auth";
import { Workspace } from "@/components/Workspace";

export default function Layout() {
  return (
    <SessionGate>
      <Workspace />
    </SessionGate>
  );
}
