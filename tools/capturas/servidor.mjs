// servidor.mjs — Backend de verdad, en local y con la base vacía, más un grupo de ejemplo que se maneja por HTTP.
// Solo para sacar capturas de la app (ver capturas.py). Nada de esto toca el servidor de producción.
import crypto from "node:crypto"; import fs from "node:fs"; import http from "node:http"; import os from "node:os"; import path from "node:path";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "capturas-"));
Object.assign(process.env, { DB_PATH: path.join(tmp, "t.db"), BLOB_DIR: path.join(tmp, "b"), MASTER_KEY: "44".repeat(32),
  JWT_SECRET: "solo-capturas", NODE_ENV: "test" });
const FOTOS = process.argv[2];
const { app } = await import("../../backend/src/server.js");
const { codeFor } = await import("../../backend/test/codes.mjs");
const cc = await import("../../backend/reference/clientcrypto.mjs");
await new Promise(r => app.listen(3000, "0.0.0.0", r));

async function api(m, p, tok, body) {
  const raw = Buffer.isBuffer(body), h = { "Content-Type": raw ? "application/octet-stream" : "application/json" };
  if (tok) h.Authorization = "Bearer " + tok;
  if (raw) h["X-Key-Version"] = "0";
  const r = await fetch("http://127.0.0.1:3000" + p, { method: m, headers: h, body: raw ? body : body && JSON.stringify(body) });
  const d = await r.json();
  if (!r.ok) throw new Error(`${m} ${p} ${r.status} ${JSON.stringify(d)}`);
  return d;
}
async function persona(name) {
  const email = name.toLowerCase() + "@example.com", kp = cc.generateKeypair();
  await api("POST", "/auth/register", null, { email, password: "ejemplo-1234", birthDate: "1990-01-01", publicKey: kp.publicKeyB64, name });
  const v = await api("POST", "/auth/verify", null, { email, code: await codeFor(email) });
  return { tok: v.token, id: v.userId, pub: kp.publicKeyB64 };
}
// Abre la clave del grupo con el código largo, igual que InviteKey.kt.
const hmac = (k, d) => crypto.createHmac("sha256", k).update(d).digest();
function abrir(blob, code) {
  const id = code.slice(0, 8), A = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
  const bits = [...code.slice(8)].map(c => A.indexOf(c).toString(2).padStart(5, "0")).join("");
  const secret = Buffer.from(bits.match(/.{8}/g).map(b => parseInt(b, 2)));
  const key = hmac(hmac("AppParejas-invite-wrap-v1", secret), Buffer.concat([Buffer.from(id), Buffer.from([1])]));
  const b = Buffer.from(blob, "base64"), d = crypto.createDecipheriv("aes-256-gcm", key, b.subarray(0, 12));
  d.setAuthTag(b.subarray(-16));
  return Buffer.concat([d.update(b.subarray(12, -16)), d.final()]);
}

const S = {};
const acciones = {
  // Lucía y Dani entran con el código largo y suben las fotos; la dueña del móvil las confirma.
  async grupo({ codigo, email }) {
    const lucia = await persona("Lucía"), dani = await persona("Dani");
    const { inviteKey } = await api("GET", "/pair/invite-key/" + codigo.slice(0, 8), lucia.tok);
    const dek = abrir(inviteKey, codigo);
    const yo = await api("POST", "/auth/login", null, { email, password: "ejemplo-1234" });
    for (const p of [lucia, dani]) {
      S.vid = (await api("POST", "/pair/accept", p.tok, { code: codigo.slice(0, 8) })).vaultId;
      await api("POST", "/vault/keys?vaultId=" + S.vid, p.tok, { forUserId: p.id, wrappedDek: cc.seal(dek, p.pub), keyVersion: 0 });
    }
    const toks = [lucia.tok, dani.tok, yo.token];
    for (const [i, f] of fs.readdirSync(FOTOS).sort().entries()) {
      const { itemId } = await api("POST", "/vault/items?vaultId=" + S.vid, toks[i % 3], cc.encryptPhoto(dek, fs.readFileSync(path.join(FOTOS, f))));
      for (const t of toks) await api("POST", `/vault/items/${itemId}/confirm?vaultId=${S.vid}`, t);
    }
    S.lucia = lucia;
  },
  // Nico entra solo con el código corto: se queda esperando a que alguien le dé la clave.
  async espera() {
    const nico = await persona("Nico"), { inviteCode } = await api("GET", `/vaults/${S.vid}/invite`, S.lucia.tok);
    await api("POST", "/pair/accept", nico.tok, { code: inviteCode });
  },
  async codigo({ email }) { return { codigo: await codeFor(email) }; },
};
http.createServer(async (q, r) => {
  const u = new URL(q.url, "http://x");
  try { r.end(JSON.stringify(await acciones[u.pathname.slice(1)](Object.fromEntries(u.searchParams)) || {})); }
  catch (e) { console.error(e); r.statusCode = 500; r.end(String(e.stack)); }
}).listen(3001, "127.0.0.1", () => console.log("listo"));
