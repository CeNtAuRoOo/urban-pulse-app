// Playwright solo usa el navegador existente y el cliente de prueba de localhost.
const assert = require("node:assert/strict");
const { chromium } = require("playwright");
const { AxeBuilder } = require("@axe-core/playwright");
const { web, secret, checkLab } = require("./test-lab.cjs");
const endpoints = new Set([web, "http://localhost:8080", "http://localhost:8081", "http://localhost:8083"]);

async function suite(run, { isolated = false } = {}) {
  let browser;
  const failures = [];
  try {
    if (!isolated) checkLab();
    browser = await chromium.launch(
      process.env.CHROME_EXECUTABLE
        ? { executablePath: process.env.CHROME_EXECUTABLE }
        : { channel: "chrome" }
    );
    async function open(width = 1440, height = 950) {
      const ctx = await browser.newContext({
        locale: "es-ES",
        viewport: { width, height },
        reducedMotion: "reduce",
        serviceWorkers: "block",
      });
      await ctx.route("**/*", (route) => {
        const url = new URL(route.request().url());
        if (!endpoints.has(url.origin) || (isolated && url.origin !== web)) {
          failures.push("Destino de red no autorizado o sin doble de prueba.");
          return route.abort();
        }
        return route.continue();
      });
      const page = await ctx.newPage();
      page.setDefaultTimeout(15000);
      page.on("pageerror", (error) => failures.push("Error en el cliente (" + error.name + ")"));
      page.on("console", (msg) => {
        if (msg.type() === "error" && !msg.text().startsWith("Failed to load resource:"))
          failures.push("Error en la consola");
      });
      const role = (role, name) => page.getByRole(role, { name, exact: typeof name === "string" });
      const button = (name) => role("button", name);
      const click = (name) => button(name).click();
      const link = (name) => role("link", name);
      const field = (label) => page.getByLabel(label, { exact: true });
      const fill = (label, value) => field(label).fill(value);
      const select = (label, value) => field(label).selectOption(value);
      const text = (value) => page.getByText(value, { exact: typeof value === "string" }).first();
      const see = (value) => text(value).waitFor();
      const visit = async (path) => {
        const url = new URL(path, web);
        assert.equal(url.origin, web);
        await page.goto(url.href, { waitUntil: "domcontentloaded", timeout: 90000 });
      };
      const expectResponse = async (path, method, status, act, port = "8080", query = {}) => {
        const response = page.waitForResponse((item) => {
          const u = new URL(item.url());
          // Otra página o filtro de la misma colección puede seguir en vuelo.
          return (
            u.port === port &&
            u.pathname === "/api/v1" + path &&
            item.request().method() === method &&
            Object.entries(query).every(([key, value]) => u.searchParams.get(key) === value)
          );
        });
        const [result] = await Promise.all([response, act()]);
        if (result.status() === 429 && status !== 429) {
          const wait = result.headers()["retry-after"];
          const period = wait && /^\d+$/.test(wait) ? " Espera " + wait + " s." : "";
          failures.push("HTTP 429 en " + method + " " + path + "." + period);
        } else if (result.status() !== status) {
          const endpoint = path.replace(/[0-9a-f-]{36}/gi, "{id}");
          const problem = await result.json().catch(() => null);
          const known = ["INVALID_INVITATION_CODE", "INVALID_VERIFICATION_CODE", "VALIDATION_ERROR"];
          const reason = known.includes(problem?.code) ? " (" + problem.code + ")" : "";
          failures.push(
            "HTTP " +
              result.status() +
              reason +
              " en " +
              method +
              " " +
              endpoint +
              ". Se esperaba " +
              status +
              "."
          );
        }
        assert.equal(result.status(), status, method + " " + path + " HTTP " + result.status());
        return result;
      };
      async function prepareLogin(name, path = "/login", group = "demo") {
        await visit(path);
        await field("Correo electrónico").waitFor({ timeout: 60000 });
        await fill("Correo electrónico", group + "." + name + "@urbanpulse.test");
        await fill("Contraseña", secret);
      }
      const submitLogin = () => expectResponse("/auth/login", "POST", 200, () => click("Entrar"));
      async function login(name, path, group) {
        await prepareLogin(name, path, group);
        await submitLogin();
        await link(/Mi perfil/)
          .first()
          .waitFor();
      }
      async function layout() {
        await page.evaluate(() => document.fonts.ready);
        const overflow = await page.evaluate(() =>
          ["html", "body", "main", "nav", "#main-content"].flatMap((selector) =>
            [...document.querySelectorAll(selector)]
              .filter((el) => el.scrollWidth > el.clientWidth + 1)
              .map(() => selector)
          )
        );
        assert.deepEqual(overflow, []);
      }
      async function accessibility(context = "") {
        await layout();
        const results = await new AxeBuilder({ page }).analyze();
        const violations = results.violations.map((v) => v.id + " (" + v.nodes.length + ")");
        if (violations.length)
          failures.push(
            "Accesibilidad en " + new URL(page.url()).pathname + " " + context + " · " + violations.join(", ")
          );
      }
      return {
        page,
        ctx,
        close: () => ctx.close(),
        button,
        click,
        link,
        field,
        fill,
        select,
        text,
        see,
        visit,
        expectResponse,
        prepareLogin,
        submitLogin,
        login,
        layout,
        accessibility,
      };
    }
    await run(open);
    if (failures.length) throw new Error("Se detectaron fallos de navegador.");
    console.log(
      isolated
        ? "Regresión con dobles aislados superada."
        : "Recorridos con las tres API y Mailpit superados."
    );
  } catch (error) {
    // No publicar correos, valores de formularios, respuestas, trazas de red ni credenciales.
    const lines = error.stack
      ?.split("\n")
      .filter((line) => /\.cjs:\d+:\d+\)?$/.test(line) && !line.includes("node_modules"))
      .slice(0, 4);
    console.error(error.name, "en el recorrido", lines?.join("\n") || "");
    for (const issue of new Set(failures)) console.error(issue);
    process.exitCode = 1;
  } finally {
    await browser?.close();
  }
}
module.exports = { suite };
