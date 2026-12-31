// Correos sin distinguir mayúsculas, respuestas que no dicen si un correo tiene cuenta, borrado de la cuenta
// desde la web y aviso al grupo cuando entra alguien.
import { codeFor } from "./codes.mjs";
import assert from "node:assert/strict";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "cuenta-"));
process.env.DB_PATH = path.join(tmp, "t.db"); process.env.BLOB_DIR = path.join(tmp, "b");
process.env.JWT_SECRET = "s"; process.env.NODE_ENV = "test";
const { app } = await import("../src/server.js"); const { db } = await import("../src/db.js");
const { codeMessage, accountExistsMessage } = await import("../src/mailer.js");
const srv = app.listen(0); await new Promise(r => srv.once("listening", r));
const base = `http://127.0.0.1:${srv.address().port}`;
const mails = []; const log = console.log; console.log = (...a) => { if (/\[DEV\]/.test(a[0])) mails.push(a[0]); else log(...a); };
async function api(tok, m, p, { json, raw } = {}) {
  const headers = tok ? { Authorization: "Bearer " + tok } : {};
  if (json) headers["Content-Type"] = "application/json";
  if (raw) headers["Content-Type"] = "application/octet-stream";
  const r = await fetch(base + p, { method: m, headers, body: json ? JSON.stringify(json) : raw });
  return { status: r.status, data: await r.json() };
}
const post = (p, json) => api(null, "POST", p, { json });
const row = (email) => db.prepare("SELECT * FROM users WHERE email = ?").get(email);
const reg = (email, extra = {}) => post("/auth/register", { email, password: "pass1234", birthDate: "1990-01-01", publicKey: "cHVi", ...extra });
async function signup(email, name) {
  await reg(email, { name });
  return (await post("/auth/verify", { email, code: await codeFor(email) })).data;
}
let ok = 0; const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); log("  ✓ " + n); ok++; };
try {
  log("\nMayúsculas en el correo");
  await reg("  Ana@X.com ");
  t("se guarda en minúsculas y sin espacios", !!row("ana@x.com"));
  const ana = (await post("/auth/verify", { email: "ANA@x.com", code: await codeFor("ana@x.com") })).data;
  t("se verifica y se entra con cualquier mayúscula", ana.token &&
    (await post("/auth/login", { email: "aNa@x.com", password: "pass1234" })).status === 200);
  await signup("vieja@x.com"); db.prepare("UPDATE users SET email = 'Vieja@X.com' WHERE email = 'vieja@x.com'").run();
  t("una cuenta antigua con mayúsculas sigue entrando", (await post("/auth/login", { email: "vieja@x.com", password: "pass1234" })).status === 200);
  const idDos = (await signup("dos@x.com")).userId;
  db.prepare("INSERT INTO users (id,email,password_hash,email_verified,created_at) SELECT 'antigua', 'Dos@x.com', password_hash, 1, 1 FROM users WHERE id = ?").run(idDos);
  const login = async (email) => (await post("/auth/login", { email, password: "pass1234" })).data.userId;
  t("si hay dos cuentas antiguas parecidas, cada una entra con su correo exacto", await login("dos@x.com") === idDos && await login("Dos@x.com") === "antigua");
  await signup("mike@x.com"); mails.length = 0;
  await post("/auth/password/reset-request", { email: "mi\u212Ae@x.com" });   // K de kelvin: en minúscula es una k
  t("el código va a la dirección guardada, no a la escrita", mails.length === 1 && mails[0].includes("mike@x.com"));

  log("\nNo se dice si un correo tiene cuenta");
  mails.length = 0;
  const nuevo = await reg("nadie@x.com"), tomado = await reg("ana@x.com", { password: "otra12345" });
  assert.deepEqual([nuevo.status, Object.keys(nuevo.data)], [tomado.status, Object.keys(tomado.data)]);
  t("registrarse responde igual con cuenta o sin ella", tomado.data.needsVerification === true);
  t("el dueño recibe un aviso, sin código", mails.some(m => m.includes("ana@x.com") && m.includes("cuenta existente")) && !row("ana@x.com").verify_code);
  t("y su contraseña no cambia", (await post("/auth/login", { email: "ana@x.com", password: "pass1234" })).status === 200);
  const v = await Promise.all(["ana@x.com", "nadie@x.com", "ni-idea@x.com"].map(email => post("/auth/verify", { email, code: "000000" })));
  t("verificar con un código malo responde igual en los tres casos", v.every(r => r.status === 400 && r.data.error === "invalid_code" && !r.data.userId));

  log("\nAviso de quién entra");
  const beto = await signup("beto@x.com", "Beto");
  const g = (await api(ana.token, "POST", "/vaults", { json: { name: "G" } })).data, q = "?vaultId=" + g.vaultId;
  await api(beto.token, "POST", "/pair/accept", { json: { code: g.inviteCode } });
  let V = (await api(ana.token, "GET", "/vault" + q)).data;
  t("el grupo ve quién entró", V.joins.length === 1 && V.joins[0].userId === beto.userId && V.joins[0].name === "Beto");
  t("y no va en events, que las apps viejas leerían como «salió»", V.events.length === 0);

  log("\nBorrar la cuenta desde la web");
  for (const p of ["/borrar-cuenta", "/delete-account"]) {
    const r = await fetch(base + p), html = await r.text();
    t(`${p} se sirve, no se puede incrustar y usa formularios POST`, r.status === 200 && /frame-ancestors 'none'/.test(r.headers.get("content-security-policy")) &&
      /Noviembrepunk/.test(html) && html.match(/<form[^>]*>/g).every(f => /method="post"/.test(f)));
  }
  const foto = async (tok) => (await api(tok, "POST", "/vault/items" + q, { raw: Buffer.from("x") })).data.itemId;
  const deAna = await foto(ana.token), deBeto = await foto(beto.token);
  const code = () => row("beto@x.com").delete_code;
  t("pedirlo para un correo sin cuenta responde igual", (await post("/auth/delete-request", { email: "ni-idea@x.com" })).data.ok === true);
  await post("/auth/password/reset-request", { email: "beto@x.com" });
  t("el código de la contraseña no sirve para borrar", (await post("/auth/delete-confirm", { email: "beto@x.com", code: await codeFor("beto@x.com") })).status === 400);
  t("sin código tampoco", (await post("/auth/delete-confirm", { email: "beto@x.com" })).status === 400);
  await post("/auth/delete-request", { email: "beto@x.com" });
  t("el código de borrar no sirve para la contraseña", (await post("/auth/password/reset-confirm", { email: "beto@x.com", code: code(), newPassword: "nueva12345" })).status === 400);
  db.prepare("UPDATE users SET delete_expires = 1 WHERE email = 'beto@x.com'").run();
  t("caducado no vale", (await post("/auth/delete-confirm", { email: "beto@x.com", code: code() })).status === 400 && !!row("beto@x.com"));
  await post("/auth/delete-request", { email: "beto@x.com" });
  t("con el código se borra la cuenta", (await post("/auth/delete-confirm", { email: "Beto@x.com", code: code() })).status === 200 && !row("beto@x.com"));
  V = (await api(ana.token, "GET", "/vault" + q)).data;
  t("con sus fotos, y las de los demás siguen", V.items.length === 1 && V.items[0].id === deAna && deBeto);
  t("la sesión que tenía abierta deja de valer", (await api(beto.token, "GET", "/vaults")).status === 401 &&
    (await post("/auth/refresh", { refreshToken: beto.refreshToken })).status === 401);
  t("su nombre no queda en los avisos del grupo", !JSON.stringify([V.events, V.joins]).includes("Beto") && V.events[0].kind === "left");

  log("\nClave de la cuenta y códigos");
  const caro = await signup("caro@x.com", "Caro");
  t("la clave de la cuenta no se cambia con la sesión", (await api(caro.token, "POST", "/auth/public-key", { json: { publicKey: "b3RyYQ==" } })).status === 409 &&
    row("caro@x.com").public_key === "cHVi");
  t("mandar la misma no molesta", (await api(caro.token, "POST", "/auth/public-key", { json: { publicKey: "cHVi" } })).status === 200);
  db.prepare("UPDATE users SET public_key = NULL WHERE email = 'caro@x.com'").run();
  t("una cuenta sin clave sí la puede poner", (await api(caro.token, "POST", "/auth/public-key", { json: { publicKey: "bnVldmE=" } })).status === 200 &&
    row("caro@x.com").public_key === "bnVldmE=");
  const reset = (c) => post("/auth/password/reset-confirm", { email: "caro@x.com", code: c, newPassword: "otra-clave-1" });
  await post("/auth/password/reset-request", { email: "caro@x.com" });
  const bueno = await codeFor("caro@x.com"), malo = bueno === "111111" ? "222222" : "111111";
  for (let i = 0; i < 4; i++) await reset(malo);
  t("con cuatro fallos el código sigue valiendo", await codeFor("caro@x.com") === bueno);
  await reset(malo);
  t("al quinto fallo deja de valer, también el bueno", (await reset(bueno)).status === 400 && !(await codeFor("caro@x.com")));
  await post("/auth/password/reset-request", { email: "caro@x.com" });
  t("uno nuevo empieza de cero", (await reset(malo)).status === 400 && (await reset(await codeFor("caro@x.com"))).status === 200);
  await post("/auth/delete-request", { email: "caro@x.com" });
  for (let i = 0; i < 5; i++) await post("/auth/delete-confirm", { email: "caro@x.com", code: "000000" });
  t("igual con el código para borrar la cuenta", !row("caro@x.com").delete_code && !!row("caro@x.com"));

  log("\nCopias en /health");
  const health = async () => (await (await fetch(base + "/health")).json()).backup;
  const mark = path.join(tmp, "backup-ok");
  t("sin marca no dice nada", await health() === undefined);
  fs.writeFileSync(mark, "");
  t("copia reciente", await health() === "ok");
  fs.utimesSync(mark, new Date(), new Date(Date.now() - 37 * 3600_000));
  t("copia atrasada", await health() === "old");

  log("\nTextos de los correos");
  for (const l of ["es", "en"]) {
    const texts = ["verify", "reset", "delete"].map(k => codeMessage(k, "123456", l));
    t(`cada correo dice para qué es el código (${l})`, new Set(texts.map(x => x.subject)).size === 3 && texts.every(x => x.text.includes("123456")) && !/\d{6}/.test(accountExistsMessage(l).text));
  }
  log(`\nCUENTA OK (${ok})`);
} catch (e) { console.error("FALLO:", e.stack || e.message); process.exitCode = 1; }
finally { srv.close(); fs.rmSync(tmp, { recursive: true, force: true }); setTimeout(() => process.exit(), 50); }
