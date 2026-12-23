// moderacion.mjs — Términos, denuncias, bloqueos y suspensión de cuentas.
import { codeFor } from "./codes.mjs";
import { execFileSync } from "node:child_process";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "moder-"));
process.env.DB_PATH = path.join(tmp, "t.db"); process.env.BLOB_DIR = path.join(tmp, "b");
process.env.MASTER_KEY = "55".repeat(32); process.env.JWT_SECRET = "s"; process.env.NODE_ENV = "test";
const { app } = await import("../src/server.js"); const { db } = await import("../src/db.js");
const srv = app.listen(0); await new Promise(r => srv.once("listening", r));
const base = `http://127.0.0.1:${srv.address().port}`;
async function api(m, p, tok, json, raw) {
  const h = {}; if (tok) h.Authorization = "Bearer " + tok;
  if (json) h["Content-Type"] = "application/json"; if (raw) h["Content-Type"] = "application/octet-stream";
  const r = await fetch(base + p, { method: m, headers: h, body: raw || (json && JSON.stringify(json)) });
  return { status: r.status, data: (r.headers.get("content-type") || "").includes("json") ? await r.json() : await r.text() };
}
let ok = 0; const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); console.log("  ✓ " + n); ok++; };
async function mk(email, name) {
  await api("POST", "/auth/register", null, { email, password: "pass1234", birthDate: "1990-01-01", publicKey: "k", name });
  const v = await api("POST", "/auth/verify", null, { email, code: await codeFor(email) });
  return { tok: v.data.token, refresh: v.data.refreshToken, id: v.data.userId, email };
}
const group = async (owner, ...others) => {
  const g = (await api("POST", "/vaults", owner.tok, { name: "G" })).data;
  for (const o of others) await api("POST", "/pair/accept", o.tok, { code: g.inviteCode });
  return g.vaultId;
};
const code = async (u, vid) => (await api("GET", `/vaults/${vid}/invite`, u.tok)).data.inviteCode;
const moderate = (...a) => execFileSync(process.execPath, ["--experimental-sqlite", new URL("../src/moderate.js", import.meta.url).pathname, ...a], { env: process.env, encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] });

try {
  const a = await mk("a@x.com", "Ana"), b = await mk("b@x.com", "Beto"), c = await mk("c@x.com", "Caro"), x = await mk("x@x.com", "Xavi");

  // --- términos ---
  for (const p of ["/terminos", "/terms"]) t(`${p} disponible`, (await api("GET", p)).status === 200);
  t("aceptar los términos exige sesión", (await api("POST", "/me/terms", null, { version: "2026-12-23" })).status === 401);
  t("y una versión con forma de fecha", (await api("POST", "/me/terms", a.tok, { version: "x" })).status === 400);
  await api("POST", "/me/terms", a.tok, { version: "2026-12-23" });
  const u = db.prepare("SELECT terms_version, terms_at FROM users WHERE id = ?").get(a.id);
  t("queda guardado qué versión aceptó y cuándo", u.terms_version === "2026-12-23" && u.terms_at > 0);

  // --- denunciar ---
  const g1 = await group(a, b, c), g2 = await group(b, a);
  const item = (await api("POST", "/vault/items?vaultId=" + g1, b.tok, null, Buffer.from("cifrado"))).data.itemId;
  const rep = (who, body, g = g1) => api("POST", `/vaults/${g}/report`, who.tok, body);
  t("denunciar una foto", (await rep(a, { itemId: item, reason: "consent", details: " sin \u001b[2J permiso " })).status === 200);
  t("la denuncia va contra quien la subió", db.prepare("SELECT target FROM reports WHERE item_id = ?").get(item).target === b.id);
  t("denunciar a una persona", (await rep(a, { userId: b.id, reason: "harassment" })).status === 200);
  t("motivo desconocido no vale", (await rep(a, { userId: b.id, reason: "zzz" })).status === 400);
  t("ni un motivo que no sea texto", (await rep(a, { userId: b.id, reason: ["minor"] })).status === 400);
  t("nadie se denuncia a sí mismo", (await rep(b, { itemId: item, reason: "other" })).status === 400);
  t("quien no está en el grupo no puede denunciar", (await rep(x, { userId: b.id, reason: "other" })).status === 404);
  t("ni se denuncia a quien no está", (await rep(a, { userId: x.id, reason: "other" })).status === 404);
  t("ni una foto de otro grupo", (await rep(a, { itemId: item, reason: "other" }, g2)).status === 404);
  t("el grupo no ve la denuncia", !JSON.stringify((await api("GET", "/vault?vaultId=" + g1, b.tok)).data).includes("consent"));
  await rep(a, { userId: b.id, reason: "other", details: "y".repeat(5000) });
  t("el comentario se corta a 1000", db.prepare("SELECT max(length(details)) n FROM reports").get().n === 1000);

  // --- bloquear ---
  const block = (who, id, g = g1) => api("POST", `/vaults/${g}/members/${id}/block`, who.tok);
  t("no se bloquea a quien no está en el grupo", (await block(a, x.id)).status === 404);
  t("ni a uno mismo", (await block(a, a.id)).status === 400);
  t("ni desde fuera del grupo", (await block(x, b.id)).status === 404);
  t("bloquear", (await block(a, b.id)).status === 200);
  t("sale de todos los grupos que compartían", (await api("GET", "/vaults", b.tok)).data.vaults.length === 0);
  t("los demás del grupo siguen", (await api("GET", "/vault?vaultId=" + g1, c.tok)).data.vault.memberCount === 2);
  t("y sus fotos se borran", (await api("GET", "/vault?vaultId=" + g1, a.tok)).data.items.length === 0);
  const inv = await code(c, g1);   // lo invita otra persona del grupo
  t("no puede volver a entrar aunque lo invite otro", (await api("POST", "/pair/accept", b.tok, { code: inv })).status === 404);
  t("ni pedir la clave del código", (await api("GET", "/pair/invite-key/" + inv, b.tok)).status === 404);
  const g3 = await group(b);
  t("ni quien bloqueó entra en un grupo suyo", (await api("POST", "/pair/accept", a.tok, { code: await code(b, g3) })).status === 404);
  t("a otras personas no les afecta", (await api("POST", "/pair/accept", x.tok, { code: inv })).status === 200);
  const list = (await api("GET", "/me/blocks", a.tok)).data.blocks;
  t("la lista de bloqueos trae el nombre", list.length === 1 && list[0].userId === b.id && list[0].name === "Beto");
  t("la persona bloqueada no ve nada en la suya", (await api("GET", "/me/blocks", b.tok)).data.blocks.length === 0);
  await api("DELETE", "/me/blocks/" + a.id, b.tok);
  t("nadie quita un bloqueo ajeno", (await api("GET", "/me/blocks", a.tok)).data.blocks.length === 1);
  await api("DELETE", "/me/blocks/" + b.id, a.tok);
  t("al desbloquear puede volver con un código", (await api("POST", "/pair/accept", b.tok, { code: await code(a, g1) })).status === 200);

  // --- moderar desde la terminal ---
  const out = moderate("list");
  t("la lista enseña denuncias, sin secuencias de control", out.includes("consent") && out.includes(b.email) && !out.includes("\u001b"));
  moderate("suspend", b.id);
  t("la cuenta suspendida pierde el acceso al momento", (await api("GET", "/vaults", b.tok)).status === 401);
  t("no puede renovar la sesión", (await api("POST", "/auth/refresh", null, { refreshToken: b.refresh })).status === 401);
  t("ni volver a entrar", (await api("POST", "/auth/login", null, { email: b.email, password: "pass1234" })).data.error === "account_suspended");
  t("con la contraseña mal no se dice que está suspendida", (await api("POST", "/auth/login", null, { email: b.email, password: "zzz" })).data.error === "invalid_credentials");
  moderate("unsuspend", b.id);
  t("y se le puede devolver", (await api("POST", "/auth/login", null, { email: b.email, password: "pass1234" })).status === 200);
  moderate("close", db.prepare("SELECT id FROM reports WHERE item_id = ?").get(item).id);
  t("las cerradas salen de la lista", !moderate("list").includes("consent"));

  // --- borrar la cuenta ---
  await api("POST", `/vaults/${g1}/members/${c.id}/block`, a.tok);
  await api("POST", "/auth/delete-account", a.tok);
  t("borrar la cuenta quita sus bloqueos y su nombre de las denuncias",
    db.prepare("SELECT COUNT(*) n FROM blocks").get().n === 0 && db.prepare("SELECT COUNT(*) n FROM reports WHERE reporter IS NOT NULL").get().n === 0
    && db.prepare("SELECT COUNT(*) n FROM reports").get().n === 3);
  console.log(`\nMODERACIÓN OK (${ok})`);
} catch (e) { console.error("FALLO:", e.stack || e.message); process.exitCode = 1; }
finally { srv.close(); fs.rmSync(tmp, { recursive: true, force: true }); }
