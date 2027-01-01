import { Redirect } from "expo-router";
import { SessionGate } from "@/features/identity/auth";
import { useActor } from "@/services/session";
import { permissions } from "@/services/permissions";

function Inbox() {
  const access = permissions(useActor());
  if (access.dashboard) return <Redirect href="/dashboard" />;
  if (access.audit) return <Redirect href="/audit" />;
  return <Redirect href="/reports" />;
}
export default function Index() {
  return (
    <SessionGate>
      <Inbox />
    </SessionGate>
  );
}
