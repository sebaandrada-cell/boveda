// webflow.mjs — Integración: simula DOS clientes web (usando public/cryptoweb.js, el MISMO
// código que corre en el navegador) contra el servidor en vivo. Prueba el flujo completo E2EE
// incluyendo reparto de claves, subida/ver cifrados, recuperación con frase y borrado.
// Correr:  node --experimental-sqlite test/webflow.mjs

import { codeFor } from "./codes.mjs";
import fs from "node:fs";
import path from "node:path";
import os from "node:os";
import assert from "node:assert";
import * as C from "../public/cryptoweb.js";

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "parejas-web-"));
process.env.DB_PATH = path.join(tmp, "t.db");
process.env.BLOB_DIR = path.join(tmp, "blobs");
process.env.MASTER_KEY = "22".repeat(32);
process.env.JWT_SECRET = "web-test";
process.env.NODE_ENV = "test";

const { app } = await import("../src/server.js");
const server = app.listen(0);
await new Promise(r => server.once("listening", r));
const base = `http://127.0.0.1:${server.address().port}`;

let pass = 0; const ok = n => { console.log("  ✓ " + n); pass++; };

// Un "cliente web" con su propio estado (como una pestaña del navegador).
function Client() {
  return {
    token: null, refresh: null, uid: null, priv: null, pub: null, dek: null,
    async api(method, p, { json, raw } = {}) {
      const headers = {}; if (this.token) headers.Authorization = "Bearer " + this.token;
      let body;
      if (json !== undefined) { headers["Content-Type"] = "application/json"; body = JSON.stringify(json); }
      if (raw !== undefined) { headers["Content-Type"] = "application/octet-stream"; body = raw; }
      const res = await fetch(base + p, { method, headers, body });
      const ct = res.headers.get("content-type") || "";
      const data = ct.includes("application/json") ? await res.json() : new Uint8Array(await res.arrayBuffer());
      return { status: res.status, data };
    },
    async register(email, password, birthDate) {
      if (!this.priv) { const kp = await C.generateKeypair(); this.priv = kp.privateJwk; this.pub = kp.publicKeyB64; }
      const r = await this.api("POST", "/auth/register", { json: { email, password, birthDate, publicKey: this.pub } });
      // Verificar el email con el código (leído de la base de datos).
      const v = await this.api("POST", "/auth/verify", { json: { email, code: await codeFor(email) } });
      this.token = v.data.token; this.refresh = v.data.refreshToken; this.uid = v.data.userId; return v;
    },
    async login(email, password) {
      const r = await this.api("POST", "/auth/login", { json: { email, password } });
      if (r.status !== 200) return r;
      this.token = r.data.token; this.refresh = r.data.refreshToken; this.uid = r.data.userId;
      this.pubOnServer = r.data.publicKey;
      return r;
    },
    // Dispositivo nuevo: la clave privada solo se recupera con la frase (la contraseña no abre nada).
    async restore(phrase) {
      const rec = await this.api("GET", "/auth/recovery");
      const privRaw = await C.unwrapPrivateKey(rec.data.wrappedPrivateKey, await C.mnemonicToSecret(phrase));
      this.priv = C.jwkFromRaw(privRaw, this.pubOnServer); this.pub = this.pubOnServer;
    },
    async invite() {
      const r = await this.api("POST", "/vaults", { json: { name: "Pareja" } });
      this.dek = C.newDEK();
      await this.api("POST", "/vault/keys", { json: { forUserId: this.uid, wrappedDek: await C.seal(this.dek, this.pub) } });
      return r.data.inviteCode;
    },
    async accept(code) { await this.api("POST", "/pair/accept", { json: { code } }); },
    // Dar acceso a un integrante concreto (aprobado a mano por la persona; nunca automático).
    async grant(userId) {
      const m = await this.api("GET", "/vault/members");
      const mem = m.data.members.find(x => x.userId === userId);
      return this.api("POST", "/vault/keys", { json: { forUserId: userId, wrappedDek: await C.seal(this.dek, mem.publicKey) } });
    },
    async syncKeys() {
      if (!this.dek) {
        const r = await this.api("GET", "/vault/key");
        if (r.status === 200 && r.data.wrappedDek) this.dek = await C.open(r.data.wrappedDek, this.priv, this.pub);
      }
    },
    async setupRecovery() {
      const secret = C.newRecoverySecret();
      await this.api("POST", "/auth/recovery", { json: { wrappedPrivateKey: await C.wrapPrivateKey(C.privRawFromJwk(this.priv), secret) } });
      return C.secretToMnemonic(secret);   // frase de 12 palabras
    },
    async upload(bytes) { await this.api("POST", "/vault/items", { raw: await C.encryptPhoto(this.dek, bytes) }); },
    async content(id) { const r = await this.api("GET", `/vault/items/${id}/content`); return r.status === 200 ? await C.decryptPhoto(this.dek, r.data) : null; },
  };
}

try {
  console.log("Flujo del cliente WEB (dos clientes vs servidor en vivo)\n");
  const A = Client(), B = Client();

  await A.register("a@x.com", "claveDeA123", "1990-01-01");
  await B.register("b@x.com", "claveDeB456", "1991-02-02");
  ok("dos clientes registrados (>=18, con contraseña y clave pública)");

  const phraseA = await A.setupRecovery();
  assert.equal(phraseA.split(" ").length, 12); ok("A configura recuperación (frase de 12 palabras)");

  const code = await A.invite();
  await B.accept(code); ok("emparejados con código de invitación");

  await A.syncKeys();
  await B.syncKeys();
  assert.ok(A.dek && !B.dek); ok("B no recibe la clave sola al unirse");
  const pending = (await A.api("GET", "/vault/members")).data.members.find(m => m.userId === B.uid);
  assert.ok(pending && !pending.hasKey); ok("A ve a B esperando la clave");
  await A.grant(B.uid);   // A aprueba a B a mano
  await B.syncKeys();   // B obtiene y abre la DEK
  assert.ok(B.dek && Buffer.from(B.dek).equals(Buffer.from(A.dek))); ok("B deriva la MISMA DEK vía sealed-box");

  const photo = new TextEncoder().encode("📷 una foto íntima real");
  await A.upload(photo); ok("A sube una foto cifrada en el navegador");

  let v = await B.api("GET", "/vault");
  const itemId = v.data.items[0].id;
  await B.api("POST", `/vault/items/${itemId}/confirm`);
  await A.api("POST", `/vault/items/${itemId}/confirm`);
  ok("ambos confirman la foto como íntima");

  const got = await B.content(itemId);
  assert.ok(got && Buffer.from(got).equals(Buffer.from(photo))); ok("B descifra y ve la foto (E2EE de punta a punta)");

  // Borrado selectivo: A sube una 2da foto y B borra SOLO esa
  await A.upload(new TextEncoder().encode("segunda foto"));
  const items2 = (await A.api("GET", "/vault")).data.items;
  const extra = items2.find(i => i.id !== itemId).id;
  await B.api("DELETE", `/vault/items/${extra}?graceSeconds=0`);   // inmediato para el test
  const idsNow = (await A.api("GET", "/vault")).data.items.map(i => i.id);
  assert.ok(!idsNow.includes(extra) && idsNow.includes(itemId)); ok("borrado selectivo: se borra una foto y la otra permanece");

  // "Dispositivo nuevo" de A: el login con contraseña ya no trae la clave; hace falta la frase
  const A2 = Client();
  const lr = await A2.login("a@x.com", "claveDeA123");
  assert.equal(lr.status, 200); ok("login con contraseña en dispositivo nuevo");
  assert.ok(lr.data.wrappedPrivateKeyPw === undefined); ok("el login no entrega ninguna clave envuelta");
  await A2.restore(phraseA);
  await A2.syncKeys();
  const gotA2 = await A2.content(itemId);
  assert.ok(gotA2 && Buffer.from(gotA2).equals(Buffer.from(photo))); ok("dispositivo nuevo: reabre la foto con la frase de recuperación");

  // Borrado unilateral por B
  await B.api("POST", "/vault/destroy", { json: { graceSeconds: 0 } });
  assert.equal((await A.api("GET", `/vault/items/${itemId}/content`)).status, 410); ok("borrado unilateral: A pierde el acceso al instante");
  // No se cierra sesión: A sigue logueado y sin bóveda
  const after = await A.api("GET", "/vault");
  assert.equal(after.status, 200); assert.equal(after.data.vault, null); ok("tras borrar todo: A sigue logueado, sin bóveda");

  console.log(`\nFLUJO WEB OK (${pass})`);
} catch (e) {
  console.error("\nFALLO:", e.stack || e.message); process.exitCode = 1;
} finally {
  server.close(); fs.rmSync(tmp, { recursive: true, force: true });
}
