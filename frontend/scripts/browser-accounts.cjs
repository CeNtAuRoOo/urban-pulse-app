const assert = require("node:assert/strict");
const { suite } = require("./browser-tools.cjs");
const { emailCode, secret } = require("./test-lab.cjs");

suite(async (open) => {
  const stamp = Date.now();
  const address = "web." + stamp + "@urbanpulse.test";
  const member = await open(390, 844);
  await member.visit("/register");
  await member.see("Crea tu cuenta");
  await member.accessibility();
  await member.fill("Nombre visible", "Cuenta de recorrido");
  await member.fill("Correo electrónico", address);
  await member.fill("Contraseña", secret);
  // Solo extraemos el identificador de la cuenta recién creada.
  const response = await member.expectResponse("/auth/register", "POST", 201, () =>
    member.click("Crear cuenta")
  );
  const userId = (await response.json()).user.id;
  await member.see("Verifica tu correo");
  await member.fill("Código de verificación", "123");
  await member.click("Verificar correo");
  await member.see(/Introduce los 8 dígitos/);
  const firstCode = await emailCode(address, "verify");
  await member.expectResponse("/auth/email-verifications/resend", "POST", 202, () =>
    member.click("Solicitar otro código")
  );
  await member.see(/Reenvío solicitado/);
  const recent = await emailCode(address, "verify", firstCode);
  await member.expectResponse("/auth/email-verifications/resend", "POST", 429, () =>
    member.click("Solicitar otro código")
  );
  await member.see(/Espera \d+ s/);
  assert.ok(await member.button("Solicitar otro código").isDisabled());
  assert.ok(await member.button("Verificar correo").isEnabled());
  await member.fill("Código de verificación", recent);
  await member.expectResponse("/auth/email-verifications/confirm", "POST", 204, () =>
    member.click("Verificar correo")
  );
  await member.see("Todavía no has enviado reportes");
  await member
    .link(/Mi perfil/)
    .first()
    .click();
  await member.fill("Nombre visible", "Nombre temporal");
  await member.link("Reportes").click();
  await member.click("Seguir editando");
  assert.equal(await member.field("Nombre visible").inputValue(), "Nombre temporal");
  await member.fill("Nombre visible", "Personal municipal");
  await member.expectResponse("/users/me", "PATCH", 200, () => member.click("Guardar nombre"));
  await member.see("Nombre actualizado.");
  await member.accessibility();
  console.log(
    "OK · registro, reenvío, 429, verificación por correo local y protección de la edición en móvil"
  );

  const admin = await open();
  await admin.login("admin", "/categories");
  await admin.click("Nueva categoría");
  await admin.fill("Nombre", "Señales " + stamp);
  const category = await admin.expectResponse("/categories", "POST", 201, () => admin.click("Crear"));
  const categoryId = (await category.json()).id;
  await admin.click("Editar");
  await admin.select("Estado", "false");
  await admin.click("Guardar cambios");
  await admin.expectResponse("/categories/" + categoryId, "PATCH", 200, () => admin.click("Desactivar"));
  await admin.see("Inactivo");
  await admin.visit("/departments");
  await admin.click("Nuevo departamento");
  await admin.fill("Nombre", "Mantenimiento de prueba " + stamp);
  await admin.fill("Código", "AT" + stamp);
  const dept = await admin.expectResponse("/departments", "POST", 201, () => admin.click("Crear"));
  const departmentId = (await dept.json()).id;
  const path = "/departments/" + departmentId;
  await admin.click("Editar");
  await admin.fill("Descripción (opcional)", "Mantenimiento de señalética.");
  await admin.expectResponse(path, "PATCH", 200, () => admin.click("Guardar cambios"));
  await admin.see("Mantenimiento de señalética.");
  console.log("OK · alta y modificación de categorías y departamentos");

  let previous;
  async function invite(role, revoke = false) {
    await admin.visit("/staff-invitations/new");
    await admin.fill("Correo del destinatario", address);
    await admin.select("Permiso", role);
    if (role === "TECHNICIAN") await admin.select("Departamento", departmentId);
    await admin.click("Revisar invitación");
    const result = await admin.expectResponse("/staff-invitations", "POST", 201, () =>
      admin.click("Emitir invitación")
    );
    const invitation = await result.json();
    assert.equal(invitation.invitationCode, undefined);
    assert.ok(invitation.email === address);
    assert.equal(invitation.role, role);
    await admin.see("Detalle de invitación");
    await admin.see("Activa");
    if (revoke) {
      await admin.click("Revocar invitación");
      await admin.expectResponse("/staff-invitations/" + invitation.id + "/revocations", "POST", 204, () =>
        admin.click("Revocar")
      );
      await admin.see("Revocada");
      return;
    }
    const code = await emailCode(address, "invite", previous);
    previous = code;
    await member.fill("Código de invitación", code);
    const redemption = "/users/me/staff-invitation-redemptions";
    const redeemed = await member.expectResponse(redemption, "POST", 200, async () => {
      const [sent] = await Promise.all([
        member.page.waitForRequest(
          (req) => req.method() === "POST" && new URL(req.url()).pathname === "/api/v1" + redemption
        ),
        member.click("Canjear invitación"),
      ]);
      // Compara en memoria. Una aserción de igualdad directa podría imprimir ambos valores.
      assert.ok(sent.postDataJSON().invitationCode === code);
    });
    const applied = await redeemed.json();
    assert.equal(applied.invitationId, invitation.id);
    assert.equal(applied.role, role);
    await member.see(/Invitación canjeada/);
    await member.page.getByRole("heading", { name: "Mi perfil", exact: true }).waitFor();
    await member.field("Código de invitación").waitFor();
    await admin.visit("/staff-invitations/" + invitation.id);
    await admin.see("Canjeada");
  }
  await invite("OPERATOR");
  await member.link("Revisión").waitFor();
  await invite("TECHNICIAN");
  await member.see("Personal técnico");
  await member.click("Menú");
  await member.link("Mi trabajo").waitFor();
  await member.link("Revisar reportes").waitFor();
  await member.page.keyboard.press("Escape");
  await invite("AUDITOR", true);
  await admin.visit("/staff-invitations");
  await admin.click("Filtros");
  await admin.fill("Correo exacto", address);
  await admin.select("Permiso", "TECHNICIAN");
  await admin.select("Estado", "REDEEMED");
  await admin.select("Departamento", departmentId);
  await admin.click("Aplicar filtros");
  await admin.see("1 resultado");
  console.log("OK · invitaciones, canje, permisos acumulados, revocación y filtros");

  await admin.visit(path);
  await admin.click("Nuevo equipo");
  await admin.fill("Nombre", "Brigada de señales");
  await admin.fill("Código", "BR_1");
  const created = await admin.expectResponse(path + "/teams", "POST", 201, () => admin.click("Crear"));
  const team = (await created.json()).id;
  const teamPath = path + "/teams/" + team;
  await admin.click("Editar equipo");
  await admin.fill("Descripción (opcional)", "Intervenciones en las calles.");
  await admin.expectResponse(teamPath, "PATCH", 200, () => admin.click("Guardar cambios"));
  await admin.see("Intervenciones en las calles.");
  await admin.click("Incorporar persona");
  await admin.select("Personal técnico elegible", { index: 1 });
  const joined = await admin.expectResponse(teamPath + "/members", "POST", 201, () =>
    admin.click("Incorporar al equipo")
  );
  const row = await joined.json();
  assert.equal(row.userId, userId);
  await admin.button(/Personal municipal/).click();
  await admin.button("Finalizar adscripción").waitFor();
  await admin.layout();
  await admin.expectResponse(teamPath + "/members/" + row.id + "/termination", "POST", 200, () =>
    admin.click("Finalizar adscripción")
  );
  await admin.see(/Adscripción finalizada/);
  const target = "/users/" + userId;
  await admin.visit("/users");
  await admin.field("Rol o pertenencia vigente").waitFor();
  const accounts = await admin.expectResponse("/users", "GET", 200, () =>
    admin.select("Rol o pertenencia vigente", "TECHNICIAN")
  );
  assert.equal(new URL(accounts.url()).searchParams.get("role"), "TECHNICIAN");
  const account = admin.page.locator('a[href="' + target + '"]');
  await account.waitFor();
  await account.click();
  await admin.click("Finalizar pertenencia");
  await admin.expectResponse(
    path + "/memberships/" + row.departmentMembershipId + "/termination",
    "POST",
    200,
    () => admin.button("Finalizar pertenencia").last().click()
  );
  await admin.click("Pertenencias · Finalizadas");
  await admin.see(/Personal técnico · Finalizada/);
  await member.click("Actualizar permisos");
  await member.see(/Personal técnico · Finalizada/);
  await member.click("Menú");
  assert.equal(await member.link("Mi trabajo").count(), 0);
  await member.page.keyboard.press("Escape");
  console.log("OK · equipos, versiones, adscripción, fin de pertenencia y pérdida de ámbito");

  await member.click("Cambiar contraseña");
  await member.fill("Contraseña actual", secret);
  await member.fill("Nueva contraseña", secret + "p");
  await member.fill("Repite la nueva contraseña", secret + "p");
  await member.expectResponse("/users/me/password-changes", "POST", 204, () =>
    member.click("Guardar contraseña")
  );
  await member.see(/Contraseña modificada/);
  await member.fill("Correo electrónico", address);
  await member.fill("Contraseña", secret + "p");
  await member.expectResponse("/auth/login", "POST", 200, () => member.click("Entrar"));
  await member
    .link(/Mi perfil/)
    .first()
    .waitFor();
  if (new URL(member.page.url()).pathname !== "/profile")
    await member
      .link(/Mi perfil/)
      .first()
      .click();
  await member.field("Nombre visible").waitFor();
  await admin.click("Desactivar cuenta");
  await admin.expectResponse(target, "PATCH", 200, () => admin.click("Desactivar"));
  await admin.see("Cuenta desactivada.");
  await member.click("Actualizar permisos");
  await member.see(/sesión ya no es válida/);
  assert.equal(await member.page.evaluate(() => sessionStorage.getItem("urbanpulse.session.v1")), null);
  await admin.click("Reactivar cuenta");
  await admin.expectResponse(target, "PATCH", 200, () => admin.click("Reactivar"));
  await admin.see("Cuenta reactivada.");
  await admin.click("Cerrar sesión");
  await admin.see("Has cerrado la sesión.");
  await admin.close();
  await member.close();
  console.log("OK · cambio de clave, revocación de sesión, reactivación y salida");
});
