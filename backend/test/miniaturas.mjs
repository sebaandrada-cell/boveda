// Miniaturas: van cifradas, solo las manda quien subió la foto, siguen la misma regla que ella (aceptarla antes) y
// se borran con ella por todos los caminos. También: cuándo llegó cada foto, y que una app sin miniaturas sigue igual.
import { codeFor } from "./codes.mjs";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
import * as cc from "../reference/clientcrypto.mjs";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "mini-")), BLOBS = path.join(tmp, "b");
process.env.DB_PATH = path.join(tmp, "t.db"); process.env.BLOB_DIR = BLOBS;
process.env.JWT_SECRET = "s"; process.env.NODE_ENV = "test";
const { app, sweepAllExpiredItems, sweepExpiredVaults } = await import("../src/server.js"); const { db } = await import("../src/db.js");
const srv = app.listen(0); await new Promise(r => srv.once("listening", r));
const base = `http://127.0.0.1:${srv.address().port}`;
async function api(tok, m, p, { json, raw, ver } = {}) {
  const headers = { Authorization: "Bearer " + tok };
  if (json) headers["Content-Type"] = "application/json";
  if (raw) headers["Content-Type"] = "application/octet-stream";
  if (ver !== undefined) headers["X-Key-Version"] = String(ver);
  const r = await fetch(base + p, { method: m, headers, body: json ? JSON.stringify(json) : raw });
  const bin = r.headers.get("content-type")?.includes("octet-stream");
  return { status: r.status, data: bin ? Buffer.from(await r.arrayBuffer()) : await r.json() };
}
let ok = 0; const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); console.log("  ✓ " + n); ok++; };
async function signup(email) {
  await api("", "POST", "/auth/register", { json: { email, password: "pass1234", birthDate: "1990-01-01", publicKey: "cHVi" } });
  return (await api("", "POST", "/auth/verify", { json: { email, code: await codeFor(email) } })).data;
}
const files = () => fs.readdirSync(BLOBS).length;
try {
  const ana = await signup("ana@x.com"), beto = await signup("beto@x.com"), caro = await signup("caro@x.com");
  const A = ana.token, B = beto.token, dek = cc.newDEK();
  const foto = Buffer.from("foto grande"), mini = Buffer.from("foto pequeña");
  const group = async () => {
    const g = (await api(A, "POST", "/vaults", { json: { name: "G" } })).data;
    await api(B, "POST", "/pair/accept", { json: { code: g.inviteCode } });
    return "?vaultId=" + g.vaultId;
  };
  let q = await group();
  const thumb = (tok, id, o = {}) => api(tok, "POST", `/vault/items/${id}/thumb${q}`, { raw: cc.encryptPhoto(dek, mini), ver: 0, ...o });
  const bare = async (tok = A) => (await api(tok, "POST", "/vault/items" + q, { raw: cc.encryptPhoto(dek, foto), ver: 0 })).data.itemId;
  const full = async (tok = A) => { const id = await bare(tok); await thumb(tok, id); return id; };
  const get = (tok, id, what) => api(tok, "GET", `/vault/items/${id}/${what}${q}`);
  const list = async (tok) => (await api(tok, "GET", "/vault" + q)).data.items;

  console.log("\nSubir y ver");
  const t0 = Date.now(), id = await bare();
  let it = (await list(B))[0];
  t("sin miniatura lo dice", it.hasThumb === false && (await get(A, id, "thumb")).status === 404);
  t("dice cuándo llegó", it.createdAt >= t0 && it.createdAt <= Date.now());
  t("solo la manda quien subió la foto", (await thumb(B, id)).status === 403);
  t("alguien de fuera no llega a la foto", (await thumb(caro.token, id)).status === 404);
  t("con otra versión de la clave no entra", (await thumb(A, id, { ver: 1 })).status === 409 && (await thumb(A, id, { ver: undefined })).status === 409);
  t("vacía no entra", (await thumb(A, id, { raw: undefined })).status === 400);
  t("demasiado grande no entra", (await thumb(A, id, { raw: Buffer.alloc(256 * 1024 + 1) })).status === 413);
  t("de una foto que no existe, 404", (await thumb(A, "nada")).status === 404);
  t("la de verdad entra", (await thumb(A, id)).status === 200 && (await list(B))[0].hasThumb === true);
  t("y no se puede cambiar", (await thumb(A, id)).status === 409);
  t("sin aceptar la foto no se ve la miniatura", (await get(B, id, "thumb")).status === 403);
  await api(B, "POST", `/vault/items/${id}/confirm${q}`);
  const got = await get(B, id, "thumb");
  t("al aceptarla se abre con la clave del grupo", cc.decryptPhoto(dek, got.data).equals(mini));
  t("en el disco va cifrada", !fs.readFileSync(path.join(BLOBS, id + "-thumb.bin")).includes(mini));
  t("la foto entera sigue igual", cc.decryptPhoto(dek, (await get(B, id, "content")).data).equals(foto));

  console.log("\nBorrar");
  t("hay dos archivos", files() === 2);
  await api(A, "DELETE", `/vault/items/${id}${q}&graceSeconds=0`);
  t("al borrar la foto se van los dos", files() === 0);
  let x = await full(); await api(A, "DELETE", `/vault/items/${x}${q}&graceSeconds=60`);
  db.prepare("UPDATE items SET delete_at = 1").run(); sweepAllExpiredItems();
  t("al vencer el plazo (barredor)", files() === 0);
  x = await full(); await api(A, "DELETE", `/vault/items/${x}${q}&graceSeconds=60`);
  db.prepare("UPDATE items SET delete_at = 1").run(); await list(A);
  t("al vencer el plazo (abriendo el grupo)", files() === 0);
  await full(); await api(A, "POST", "/vault/clear" + q, { json: { graceSeconds: 0 } });
  t("al vaciar el grupo", files() === 0);
  await full(B); await api(A, "POST", `/vaults/${q.split("=")[1]}/members/${beto.userId}/remove`, { json: {} });
  t("al sacar a quien la subió", files() === 0);
  q = await group(); await full(); await api(A, "POST", "/vault/destroy" + q, { json: { graceSeconds: 60 } });
  db.prepare("UPDATE vaults SET destroy_at = 1 WHERE status = 'pending_destroy'").run(); sweepExpiredVaults();
  t("al borrar el grupo", files() === 0);
  q = await group(); await full(); await full(B);
  await api(B, "POST", "/auth/delete-account", { json: {} });
  t("al borrar la cuenta, las suyas", files() === 2);
  await api(A, "POST", `/vaults/${q.split("=")[1]}/leave`, { json: { deletePhotos: false } });
  t("al salir la última persona, las que quedaban", files() === 0);
  console.log(`\nMINIATURAS OK (${ok})`);
} catch (e) { console.error("FALLO:", e.stack || e.message); process.exitCode = 1; }
finally { srv.close(); fs.rmSync(tmp, { recursive: true, force: true }); }
