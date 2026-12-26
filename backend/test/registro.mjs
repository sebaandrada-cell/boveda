// registro.mjs — Registro pendiente: otro registro con distinta contraseña no hereda la cuenta, el
// login SSO limpia lo que dejó el registro pendiente, y un campo que no es texto da 400.
import { codeFor } from "./codes.mjs";
import crypto from "node:crypto";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "registro-"));
process.env.DB_PATH = path.join(tmp, "t.db"); process.env.BLOB_DIR = path.join(tmp, "b");
process.env.MASTER_KEY = "77".repeat(32); process.env.JWT_SECRET = "s"; process.env.NODE_ENV = "test";
process.env.GOOGLE_CLIENT_ID = "cliente-de-prueba";
// Sin SMTP los correos salen por consola: se guardan aquí para poder comprobarlos.
const mails = []; const log = console.log; console.log = (...a) => { if (/\[DEV\]/.test(a[0])) mails.push(a[0]); else log(...a); };
const { app } = await import("../src/server.js");
const { primeJwksForTests } = await import("../src/sso.js");
const { db } = await import("../src/db.js");
const srv = app.listen(0); await new Promise(r => srv.once("listening", r));
const base = `http://127.0.0.1:${srv.address().port}`;
const post = async (p, json, raw) => {
  const r = await fetch(base + p, { method: "POST", headers: { "Content-Type": "application/json" }, body: raw ?? JSON.stringify(json) });
  const ct = r.headers.get("content-type") || "";
  return { status: r.status, data: ct.includes("json") ? await r.json() : await r.text() };
};
const alive = async () => (await fetch(base + "/health")).status === 200;
const row = (email) => db.prepare("SELECT * FROM users WHERE email = ?").get(email);
let ok = 0; const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); console.log("  ✓ " + n); ok++; };
const reg = (email, password, publicKey, extra = {}) =>
  post("/auth/register", { email, password, birthDate: "1990-01-01", publicKey, ...extra });

// Token de Google firmado con una clave de prueba (sin red).
const { publicKey: rsaPub, privateKey: rsaPriv } = crypto.generateKeyPairSync("rsa", { modulusLength: 2048 });
const jwk = rsaPub.export({ format: "jwk" }); jwk.kid = "k1"; jwk.alg = "RS256";
primeJwksForTests("google", [jwk]);
const b64u = (b) => Buffer.from(b).toString("base64url");
const googleToken = (email) => {
  const h = b64u(JSON.stringify({ alg: "RS256", kid: "k1" }));
  const p = b64u(JSON.stringify({ iss: "https://accounts.google.com", aud: "cliente-de-prueba", email,
    email_verified: true, exp: Math.floor(Date.now() / 1000) + 3600 }));
  return `${h}.${p}.${b64u(crypto.sign("RSA-SHA256", Buffer.from(`${h}.${p}`), rsaPriv))}`;
};

try {
  console.log("Campos que no son texto\n");
  const malos = [
    ["/auth/register", { email: {}, password: "12345678", birthDate: "1990-01-01" }],
    ["/auth/register", { email: "b1@x.com", password: { a: 1 }, birthDate: "1990-01-01" }],
    ["/auth/resend", { email: {} }],
    ["/auth/password/reset-request", { email: [1] }],
    ["/auth/verify", { email: {}, code: "1" }],
    ["/auth/login", { email: "a@x.com", password: {} }],
    ["/auth/sso", { provider: "google", idToken: {} }],
  ];
  for (const [p, body] of malos) {
    const r = await post(p, body);
    t(`${p} con un objeto en un campo de texto → 400 invalid_field`, r.status === 400 && r.data.error === "invalid_field");
  }
  t("el servidor sigue vivo después de todo eso", await alive());
  const jsonRoto = await post("/auth/login", null, "{no es json");
  t("JSON mal formado → 400 en JSON, sin página de error", jsonRoto.status === 400 && typeof jsonRoto.data === "object");

  console.log("\nRe-registro de una cuenta sin verificar\n");
  // La víctima se registra; el atacante repite el registro con otra contraseña y otra clave.
  await reg("victima@x.com", "VictimaPass1", "PUB_VICTIMA");
  const c1 = await codeFor("victima@x.com");
  const atk = await reg("victima@x.com", "AtacantePass1", "PUB_ATACANTE");
  const comoNuevo = (r, email) => r.status === 200 && JSON.stringify(r.data) === JSON.stringify({ needsVerification: true, email });
  const avisos = (email) => mails.filter(m => m.includes(email) && m.includes("registro anulado")).length;
  t("re-registro con otra contraseña → la respuesta de siempre", comoNuevo(atk, "victima@x.com"));
  t("…y el aviso va al buzón", avisos("victima@x.com") === 1);
  const r1 = row("victima@x.com");
  t("el registro pendiente queda anulado: sin contraseña, sin clave pública, sin código",
    !r1.password_hash && !r1.public_key && !r1.verify_code && r1.email_verified === 0);
  t("la clave del atacante no quedó guardada", r1.public_key !== "PUB_ATACANTE");
  const v1 = await post("/auth/verify", { email: "victima@x.com", code: c1 });
  t("el código anterior ya no verifica la cuenta", v1.status === 400);
  const login = await post("/auth/login", { email: "victima@x.com", password: "AtacantePass1" });
  t("el atacante no puede entrar: ve lo mismo que cualquier registro sin verificar, sin sesión",
    login.status === 403 && login.data.error === "email_not_verified" && !login.data.token && !login.data.refreshToken);
  const otra = await reg("victima@x.com", "VictimaPass1", "PUB_VICTIMA");
  t("durante la espera nadie puede volver a registrar ese correo",
    comoNuevo(otra, "victima@x.com") && avisos("victima@x.com") === 2 && !row("victima@x.com").password_hash && !row("victima@x.com").verify_code);
  const rs = await post("/auth/resend", { email: "victima@x.com" });
  t("reenviar el código no genera ninguno para la cuenta anulada", rs.status === 200 && !row("victima@x.com").verify_code);
  t("…pero repite el aviso, para que quien espera un código sepa qué pasa", avisos("victima@x.com") === 3);
  // Pasada la espera, el siguiente registro empieza de cero.
  db.prepare("UPDATE users SET verify_expires = ? WHERE email = ?").run(Date.now() - 1, "victima@x.com");
  const nuevo = await reg("victima@x.com", "VictimaPass1", "PUB_VICTIMA");
  t("pasados 15 minutos el registro vuelve a funcionar", nuevo.status === 200 && row("victima@x.com").public_key === "PUB_VICTIMA");
  const v2 = await post("/auth/verify", { email: "victima@x.com", code: await codeFor("victima@x.com") });
  t("…y la víctima verifica con sus propias credenciales", v2.status === 200 && v2.data.token);
  const lv = await post("/auth/login", { email: "victima@x.com", password: "VictimaPass1" });
  t("la víctima entra con su contraseña", lv.status === 200 && lv.data.publicKey === "PUB_VICTIMA");

  // Atacante primero: pre-registra el correo; la víctima llega después con su contraseña.
  await reg("pre@x.com", "AtacantePass1", "PUB_ATACANTE");
  const tarde = await reg("pre@x.com", "VictimaPass1", "PUB_VICTIMA");
  t("pre-registro del atacante: la víctima no hereda sus credenciales", comoNuevo(tarde, "pre@x.com") && !row("pre@x.com").password_hash);

  // El mismo usuario que reintenta (misma contraseña, clave nueva tras reinstalar) sí puede.
  await reg("mismo@x.com", "MiPass1234", "PUB_VIEJA");
  const re = await reg("mismo@x.com", "MiPass1234", "PUB_NUEVA", { name: "Ana" });
  t("reintento con la misma contraseña: actualiza la clave y reenvía código", re.status === 200 && row("mismo@x.com").public_key === "PUB_NUEVA");
  const vm = await post("/auth/verify", { email: "mismo@x.com", code: await codeFor("mismo@x.com") });
  t("…y verifica", vm.status === 200);
  const tomado = await reg("mismo@x.com", "Otra12345", "PUB_X");
  t("sobre una cuenta ya verificada no cambia nada ni se delata", tomado.status === 200 && row("mismo@x.com").public_key === "PUB_NUEVA");

  console.log("\nMisma respuesta sea cual sea el estado del correo\n");
  await reg("e-pend@x.com", "OtraPass123", "P"); // pendiente de otra persona
  await reg("e-verif@x.com", "OtraPass123", "P");
  await post("/auth/verify", { email: "e-verif@x.com", code: await codeFor("e-verif@x.com") });
  // Lo que ve alguien de fuera: registra con su contraseña, entra, repite con otra y vuelve a entrar.
  const traza = async (email) => {
    const out = [];
    const paso = async (p, body) => { const r = await post(p, { email, ...body }); out.push([p, r.status, r.data]); };
    const alta = (password) => paso("/auth/register", { password, birthDate: "1990-01-01", publicKey: "Z" });
    const entrar = (password) => paso("/auth/login", { password });
    await alta("Sonda12345"); await entrar("Sonda12345"); await entrar("NoRegistrada1");
    await paso("/auth/resend", {}); await paso("/auth/verify", { code: "000000" });
    await alta("Sonda12345"); await entrar("Sonda12345");
    await alta("Sonda67890"); await entrar("Sonda67890"); await entrar("Sonda12345");
    await alta("Sonda12345"); await entrar("Sonda12345"); await entrar("Sonda67890");
    return JSON.stringify(out).replaceAll(email, "CORREO");
  };
  const libre = await traza("e-libre@x.com");
  t("un correo con registro pendiente responde como uno libre", await traza("e-pend@x.com") === libre);
  t("un correo con cuenta responde como uno libre", await traza("e-verif@x.com") === libre);
  const dueno = await post("/auth/login", { email: "e-verif@x.com", password: "OtraPass123" });
  t("la cuenta que ya existía sigue igual y su dueño entra", dueno.status === 200 && dueno.data.publicKey === "P");
  db.prepare("UPDATE users SET verify_expires = ? WHERE email = ?").run(Date.now() - 1, "e-pend@x.com");
  await reg("e-pend@x.com", "OtraPass123", "P2");
  await post("/auth/verify", { email: "e-pend@x.com", code: await codeFor("e-pend@x.com") });
  const sonda = await post("/auth/login", { email: "e-pend@x.com", password: "Sonda12345" });
  t("una contraseña de un registro anulado nunca da acceso", sonda.status === 401 && !sonda.data.token);

  console.log("\nSSO sobre un registro pendiente\n");
  await reg("sso@x.com", "AtacantePass1", "PUB_ATACANTE", { name: "Atacante" });
  const s = await post("/auth/sso", { provider: "google", idToken: googleToken("sso@x.com"), publicKey: "PUB_VICTIMA" });
  t("la víctima entra con Google en la fila pre-creada", s.status === 200 && s.data.token);
  const rs2 = row("sso@x.com");
  t("la cuenta queda verificada, con la clave de la víctima y sin la contraseña ni el nombre del atacante",
    rs2.email_verified === 1 && rs2.public_key === "PUB_VICTIMA" && !rs2.password_hash && !rs2.display_name && s.data.publicKey === "PUB_VICTIMA");
  const la = await post("/auth/login", { email: "sso@x.com", password: "AtacantePass1" });
  t("el atacante ya no puede entrar con su contraseña", la.status === 401);
  const s2 = await post("/auth/sso", { provider: "google", idToken: googleToken("sso@x.com"), publicKey: "OTRA" });
  t("un segundo login SSO no pisa la clave pública ya guardada", s2.status === 200 && row("sso@x.com").public_key === "PUB_VICTIMA");

  t("el servidor sigue vivo al final", await alive());
  console.log(`\nREGISTRO OK (${ok})`);
} catch (e) { console.error("FALLO:", e.stack || e.message); process.exitCode = 1; }
finally { srv.close(); fs.rmSync(tmp, { recursive: true, force: true }); setTimeout(() => process.exit(), 50); }
