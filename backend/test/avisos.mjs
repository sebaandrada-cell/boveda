// Avisos sin contenido: la llave de avisos solo dice cuándo pasó lo último que hizo otra persona, y deja de valer al
// desactivarlos, cerrar sesión, cambiar la contraseña, suspender o borrar la cuenta, o al mes.
import { codeFor } from "./codes.mjs";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "avisos-"));
process.env.DB_PATH = path.join(tmp, "t.db"); process.env.BLOB_DIR = path.join(tmp, "b");
process.env.JWT_SECRET = "s"; process.env.NODE_ENV = "test";
const { app } = await import("../src/server.js"); const { db } = await import("../src/db.js");
const srv = app.listen(0); await new Promise(r => srv.once("listening", r));
const base = `http://127.0.0.1:${srv.address().port}`;
async function api(tok, m, p, { json, raw } = {}) {
  const headers = tok ? { Authorization: "Bearer " + tok } : {};
  if (json) headers["Content-Type"] = "application/json";
  if (raw) { headers["Content-Type"] = "application/octet-stream"; headers["X-Key-Version"] = "0"; }
  const r = await fetch(base + p, { method: m, headers, body: json ? JSON.stringify(json) : raw });
  return { status: r.status, data: await r.json() };
}
let ok = 0; const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); console.log("  ✓ " + n); ok++; };
async function signup(email) {
  await api(null, "POST", "/auth/register", { json: { email, password: "pass1234", birthDate: "1990-01-01", publicKey: "cHVi", name: email[0] } });
  return (await api(null, "POST", "/auth/verify", { json: { email, code: await codeFor(email) } })).data;
}
const pausa = () => new Promise(r => setTimeout(r, 5));
try {
  const ana = await signup("ana@x.com"), beto = await signup("beto@x.com"), caro = await signup("caro@x.com");
  const llave = async (tok, old) => (await api(tok, "POST", "/me/news-token", { json: { old } })).data.token;
  const news = (k) => api(k, "GET", "/news"), latest = async (k) => (await news(k)).data.latest;
  const g = (await api(ana.token, "POST", "/vaults", { json: { name: "Secreto" } })).data, q = "?vaultId=" + g.vaultId;
  const sube = async (tok) => { await pausa(); return (await api(tok, "POST", "/vault/items" + q, { raw: Buffer.from("cifrado") })).data.itemId; };

  console.log("\nQué cuenta como novedad");
  t("hace falta sesión para pedir la llave", (await api(null, "POST", "/me/news-token", { json: {} })).status === 401);
  let A = await llave(ana.token); const B = await llave(beto.token), C = await llave(caro.token);
  t("sin nada nuevo, 0", await latest(A) === 0);
  await sube(ana.token);
  t("lo propio no es novedad", await latest(A) === 0);
  await pausa(); await api(beto.token, "POST", "/pair/accept", { json: { code: g.inviteCode } });
  const join = await latest(A);
  t("que alguien entre sí", join > 0);
  t("quien entra ve como nuevo lo que ya había", await latest(B) > 0);
  const foto = await sube(beto.token), alSubir = await latest(A);
  t("una foto de otra persona sí", alSubir > join);
  t("a quien no está en el grupo no le dice nada", await latest(C) === 0);
  t("la respuesta no lleva nada más", Object.keys((await news(A)).data).join() === "latest");
  const grupos = async () => (await api(ana.token, "GET", "/vaults")).data.vaults;
  t("la lista de grupos dice en cuál", (await grupos())[0].latestAt === alSubir);
  await api(beto.token, "DELETE", `/vault/items/${foto}${q}&graceSeconds=60`);
  t("una foto que se está borrando ya no cuenta", await latest(A) === join);

  console.log("\nPara qué sirve la llave");
  t("no abre la sesión", (await api(A, "GET", "/vaults")).status === 401 && (await api(A, "GET", "/vault" + q)).status === 401);
  t("la sesión no sirve de llave", (await news(ana.token)).status === 401);
  t("inventada o ausente, 401", (await news("nada")).status === 401 && (await news(null)).status === 401);
  t("en la base solo está su hash", !JSON.stringify(db.prepare("SELECT * FROM news_tokens").all()).includes(A));

  console.log("\nCuándo deja de valer");
  const vieja = A; A = await llave(ana.token, vieja);
  t("al cambiarla por otra", (await news(vieja)).status === 401 && (await news(A)).status === 200);
  await api(null, "POST", "/news/off", { json: { token: A } });
  t("al desactivar los avisos", (await news(A)).status === 401);
  A = await llave(ana.token); await api(null, "POST", "/auth/logout", { json: { refreshToken: ana.refreshToken, newsToken: A } });
  t("al cerrar sesión en ese móvil", (await news(A)).status === 401);
  A = await llave(ana.token); db.prepare("UPDATE news_tokens SET created_at = created_at - 31 * 86400000 WHERE user_id = ?").run(ana.userId);
  t("al mes sin abrir la app", (await news(A)).status === 401);
  const muchas = []; for (let i = 0; i < 12; i++) muchas.push(await llave(ana.token));
  t("hay 10 como mucho y se van las más antiguas", (await news(muchas[1])).status === 401 && (await news(muchas[2])).status === 200);
  await api(null, "POST", "/auth/password/reset-request", { json: { email: "ana@x.com" } });
  const code = db.prepare("SELECT verify_code c FROM users WHERE id = ?").get(ana.userId).c;
  t("al cambiar la contraseña", (await api(null, "POST", "/auth/password/reset-confirm", { json: { email: "ana@x.com", code, newPassword: "otra12345" } })).status === 200
    && (await news(muchas[11])).status === 401);
  db.prepare("UPDATE users SET suspended_at = 1 WHERE id = ?").run(caro.userId);
  t("con la cuenta suspendida", (await news(C)).status === 401);
  await api(beto.token, "POST", "/auth/delete-account", { json: {} });
  t("al borrar la cuenta", (await news(B)).status === 401 && db.prepare("SELECT COUNT(*) c FROM news_tokens WHERE user_id = ?").get(beto.userId).c === 0);
  console.log(`\n✅ avisos: ${ok} comprobaciones\n`);
} catch (e) { console.error(e); process.exitCode = 1; }
finally { srv.close(); fs.rmSync(tmp, { recursive: true, force: true }); }
process.exit();
