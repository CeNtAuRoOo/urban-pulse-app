import { Redirect } from "expo-router";
import { SessionGate } from "@/features/identity/auth";
import { useActor } from "@/services/session";
import { permissions } from "@/services/permissions";

function Inbox() {
  const access = permissions(useActor());
  if (access.staff) return <Redirect href="/review" />;
  if (access.coordination.length) return <Redirect href="/departmental" />;
  if (access.technical.length) return <Redirect href="/assigned" />;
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
