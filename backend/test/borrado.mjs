// Borrado diferido: solo lo cancela quien lo pidió, nadie más puede apropiárselo ni alargarlo, y los grupos
// vencidos se borran solos. También: cambiar la contraseña cierra las sesiones abiertas.
import { codeFor } from "./codes.mjs";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "borrado-"));
process.env.DB_PATH = path.join(tmp, "t.db"); process.env.BLOB_DIR = path.join(tmp, "b");
process.env.JWT_SECRET = "s"; process.env.NODE_ENV = "test";
const { app, sweepExpiredVaults } = await import("../src/server.js"); const { db } = await import("../src/db.js");
const srv = app.listen(0); await new Promise(r => srv.once("listening", r));
const base = `http://127.0.0.1:${srv.address().port}`;
async function api(tok, m, p, { json, raw } = {}) {
  const headers = tok ? { Authorization: "Bearer " + tok } : {};
  if (json) headers["Content-Type"] = "application/json";
  if (raw) headers["Content-Type"] = "application/octet-stream";
  const r = await fetch(base + p, { method: m, headers, body: json ? JSON.stringify(json) : raw });
  return { status: r.status, data: await r.json() };
}
let ok = 0; const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); console.log("  ✓ " + n); ok++; };
async function signup(email) {
  await api(null, "POST", "/auth/register", { json: { email, password: "pass1234", birthDate: "1990-01-01", publicKey: "cHVi" } });
  return (await api(null, "POST", "/auth/verify", { json: { email, code: await codeFor(email) } })).data;
}
try {
  const ana = await signup("ana@x.com"), beto = await signup("beto@x.com");
  const A = ana.token, B = beto.token;
  const newGroup = async () => {
    const g = (await api(A, "POST", "/vaults", { json: { name: "G" } })).data;
    await api(B, "POST", "/pair/accept", { json: { code: g.inviteCode } });
    return g.vaultId;
  };
  const vid = await newGroup(), q = "?vaultId=" + vid;
  const upload = async () => (await api(A, "POST", "/vault/items" + q, { raw: Buffer.from("x") })).data.itemId;
  const row = (id) => db.prepare("SELECT delete_at, deleted_by FROM items WHERE id = ?").get(id);
  const del = (tok, id, s) => api(tok, "DELETE", `/vault/items/${id}${q}&graceSeconds=${s}`);
  const cancel = (tok, id) => api(tok, "POST", `/vault/items/${id}/delete/cancel${q}`);

  console.log("\nUna foto");
  let id = await upload();
  await del(A, id, 60);
  t("quien lo pidió puede cancelar", (await cancel(A, id)).status === 200 && row(id).delete_at === null);
  await del(A, id, 60);
  const at = row(id).delete_at;
  const again = await del(B, id, 100000);
  t("repetirlo no alarga el plazo", row(id).delete_at === at && again.data.deleteAt === at);
  t("la otra persona no puede cancelar", (await cancel(B, id)).status === 403);
  t("si lo pidieron las dos, tampoco la primera", (await cancel(A, id)).status === 403);
  await api(B, "POST", "/vault/clear/cancel" + q, { json: {} });
  t("cancelar todos no toca los borrados ajenos", row(id).delete_at === at);
  await del(B, id, 5);
  t("sí se puede adelantar", row(id).delete_at < at);

  console.log("\nTodas las fotos");
  id = await upload(); const id2 = await upload();
  await del(A, id, 60);
  await api(B, "POST", "/vault/clear" + q, { json: { graceSeconds: 100000 } });
  await api(B, "POST", "/vault/clear/cancel" + q, { json: {} });
  t("vaciar y deshacer no anula el borrado de otra persona", row(id).delete_at !== null);
  t("pero sí deshace lo que solo pidió quien vacía", row(id2).delete_at === null);

  console.log("\nEl grupo entero");
  const vault = (v) => db.prepare("SELECT * FROM vaults WHERE id = ?").get(v);
  const destroy = (tok, s) => api(tok, "POST", "/vault/destroy" + q, { json: { graceSeconds: s } });
  const undo = (tok) => api(tok, "POST", "/vault/destroy/cancel" + q, { json: {} });
  await destroy(A, 60);
  t("quien lo pidió puede cancelar", (await undo(A)).status === 200 && vault(vid).status === "active");
  await destroy(A, 60);
  const dat = vault(vid).destroy_at;
  await destroy(B, 100000);
  t("repetirlo no alarga el plazo", vault(vid).destroy_at === dat);
  t("la otra persona no puede cancelar", (await undo(B)).status === 403);

  await api(A, "POST", "/vault/keys" + q, { json: { forUserId: ana.userId, wrappedDek: "eA==" } });
  const blob = db.prepare("SELECT blob_path FROM items WHERE id = ?").get(id).blob_path;
  t("el barredor no toca un grupo dentro de plazo", sweepExpiredVaults() === 0 && fs.existsSync(blob));
  db.prepare("UPDATE vaults SET destroy_at = ? WHERE id = ?").run(Date.now() - 1000, vid);
  t("el barredor borra el grupo vencido sin que nadie abra la app", sweepExpiredVaults() === 1);
  const count = (tb) => db.prepare(`SELECT COUNT(*) c FROM ${tb} WHERE vault_id = ?`).get(vid).c;
  t("sin fotos, claves ni integrantes", ["items", "vault_keys", "vault_members"].every(tb => count(tb) === 0));
  t("blob borrado del disco", !fs.existsSync(blob));
  t("no se repite", sweepExpiredVaults() === 0);

  console.log("\nCambio de contraseña");
  await api(null, "POST", "/auth/password/reset-request", { json: { email: "ana@x.com" } });
  const r = await api(null, "POST", "/auth/password/reset-confirm", { json: { email: "ana@x.com", code: await codeFor("ana@x.com"), newPassword: "nueva-1234" } });
  t("se cambia", r.status === 200);
  t("la sesión anterior ya no se renueva", (await api(null, "POST", "/auth/refresh", { json: { refreshToken: ana.refreshToken } })).status === 401);
  t("la de otra persona sigue", (await api(null, "POST", "/auth/refresh", { json: { refreshToken: beto.refreshToken } })).status === 200);
  t("se entra con la nueva", (await api(null, "POST", "/auth/login", { json: { email: "ana@x.com", password: "nueva-1234" } })).status === 200);
  console.log(`\nBORRADO OK (${ok})`);
} catch (e) { console.error("FALLO:", e.stack || e.message); process.exitCode = 1; }
finally { srv.close(); fs.rmSync(tmp, { recursive: true, force: true }); }
