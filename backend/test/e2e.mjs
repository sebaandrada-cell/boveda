// e2e.mjs — Prueba de punta a punta del flujo E2EE.
// Simula DOS clientes reales que cifran/descifran localmente (reference/clientcrypto.mjs).
// Demuestra que el servidor solo mueve ciphertext y que el borrado es irrecuperable.
// Correr:  npm test    (usa --experimental-sqlite)

import { codeFor } from "./codes.mjs";
import fs from "node:fs";
import path from "node:path";
import os from "node:os";
import assert from "node:assert";
import * as cc from "../reference/clientcrypto.mjs";

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "parejas-test-"));
process.env.DB_PATH = path.join(tmp, "test.db");
process.env.BLOB_DIR = path.join(tmp, "blobs");
process.env.MASTER_KEY = "11".repeat(32);
process.env.JWT_SECRET = "test-jwt-secret";
process.env.NODE_ENV = "test";

const { db } = await import("../src/db.js");
const { app } = await import("../src/server.js");
const server = app.listen(0);
await new Promise(r => server.once("listening", r));
const base = `http://127.0.0.1:${server.address().port}`;

let pass = 0;
function ok(name) { console.log(`  ✓ ${name}`); pass++; }

async function api(method, pathname, { token, json, raw, mime } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  let body;
  if (json !== undefined) { headers["Content-Type"] = "application/json"; body = JSON.stringify(json); }
  if (raw !== undefined) { headers["Content-Type"] = "application/octet-stream"; if (mime) headers["X-Mime"] = mime; body = raw; }
  const res = await fetch(base + pathname, { method, headers, body });
  const ct = res.headers.get("content-type") || "";
  const data = ct.includes("application/json") ? await res.json() : Buffer.from(await res.arrayBuffer());
  return { status: res.status, data };
}

// Registra y verifica el email (el código se lee de la base de datos). Devuelve tokens.
async function reg(json) {
  const r = await api("POST", "/auth/register", { json });
  const v = await api("POST", "/auth/verify", { json: { email: json.email, code: await codeFor(json.email) } });
  return v.data;
}

try {
  console.log("E2E Bóveda (E2EE)\n");

  // --- claves de cada cliente (la privada NUNCA va al servidor) ---
  const meKeys = cc.generateKeypair();
  const exKeys = cc.generateKeypair();

  // --- validaciones de registro: contrasena y edad ---
  assert.equal((await api("POST", "/auth/register", { json: { email: "a@x.com", birthDate: "1990-01-01" } })).status, 400); ok("registro exige contrasena (>=8)");
  assert.equal((await api("POST", "/auth/register", { json: { email: "b@x.com", password: "supersecret", birthDate: "2015-01-01" } })).status, 403); ok("menores de 18 rechazados");

  // --- registrar a ambos con contrasena + clave publica + clave envuelta por contrasena ---
  const mePwSalt = cc.newPwSalt(), exPwSalt = cc.newPwSalt();
  const mePass = "claveSegura123", exPass = "otraClave456";
  const meWrapPw = cc.wrapWithPassword(cc.privateRaw(meKeys.privateKey), mePass, mePwSalt);
  const exWrapPw = cc.wrapWithPassword(cc.privateRaw(exKeys.privateKey), exPass, exPwSalt);
  // El registro pide verificacion por email (no emite tokens hasta verificar).
  const meReg = await api("POST", "/auth/register", { json: { email: "me@x.com", password: mePass, birthDate: "1990-05-10", publicKey: meKeys.publicKeyB64, wrappedPrivateKeyPw: meWrapPw, pwSalt: mePwSalt.toString("base64") } });
  assert.ok(meReg.data.needsVerification && !meReg.data.token); ok("registro pide verificacion por email (sin tokens aun)");
  // Sin SMTP (modo test) el código tampoco vuelve por HTTP: solo sale por correo o por la consola del servidor.
  assert.ok(!("devCode" in meReg.data));
  const meResend = await api("POST", "/auth/resend", { json: { email: "me@x.com" } });
  assert.ok(meResend.data.ok && !("devCode" in meResend.data)); ok("sin SMTP el código no vuelve en la respuesta (register, resend)");
  assert.equal((await api("POST", "/auth/verify", { json: { email: "me@x.com", code: "000000" } })).status, 400); ok("codigo de verificacion incorrecto rechazado");
  const me = (await api("POST", "/auth/verify", { json: { email: "me@x.com", code: await codeFor("me@x.com") } })).data;
  assert.ok(me.token && me.refreshToken); ok("verificacion correcta emite JWT + refresh");
  // login antes de verificar: rechazado
  const exReg = await api("POST", "/auth/register", { json: { email: "ex@x.com", password: exPass, birthDate: "1988-03-02", publicKey: exKeys.publicKeyB64, wrappedPrivateKeyPw: exWrapPw, pwSalt: exPwSalt.toString("base64") } });
  assert.equal((await api("POST", "/auth/login", { json: { email: "ex@x.com", password: exPass } })).status, 403); ok("login bloqueado hasta verificar el email");
  const ex = (await api("POST", "/auth/verify", { json: { email: "ex@x.com", code: await codeFor("ex@x.com") } })).data;

  // --- email ya verificado rechazado; login con contrasena ---
  assert.equal((await api("POST", "/auth/register", { json: { email: "me@x.com", password: mePass, birthDate: "1990-05-10" } })).data.token, undefined); ok("email ya verificado: no crea ni abre nada");
  assert.equal((await api("POST", "/auth/login", { json: { email: "me@x.com", password: "incorrecta" } })).status, 401); ok("login con contrasena incorrecta rechazado");
  const meLogin = (await api("POST", "/auth/login", { json: { email: "me@x.com", password: mePass } })).data;
  assert.ok(meLogin.token); ok("login correcto devuelve tokens");
  // Las apps antiguas mandan la clave privada envuelta con la contrasena: el servidor no la guarda ni la devuelve.
  assert.ok(meLogin.wrappedPrivateKeyPw === undefined && meLogin.pwSalt === undefined); ok("login NO devuelve la clave envuelta por contrasena");
  const stored = db.prepare("SELECT wrapped_private_key_pw w, pw_salt s FROM users WHERE email = ?").get("me@x.com");
  assert.ok(stored.w === null && stored.s === null); ok("el servidor no guarda la clave envuelta por contrasena");

  // --- JWT: token manipulado rechazado; refresh con rotacion ---
  assert.equal((await api("GET", "/vault", { token: me.token + "x" })).status, 401); ok("JWT manipulado es rechazado");
  const refreshed = await api("POST", "/auth/refresh", { json: { refreshToken: me.refreshToken } });
  assert.equal(refreshed.status, 200); ok("refresh renueva el access token");
  assert.equal((await api("POST", "/auth/refresh", { json: { refreshToken: me.refreshToken } })).status, 401); ok("refresh viejo invalidado (rotacion)");
  me.token = refreshed.data.token; me.refreshToken = refreshed.data.refreshToken;

  // --- emparejar ---
  const inv = (await api("POST", "/vaults", { token: me.token, json: { name: "Pareja" } })).data;
  assert.ok(inv.inviteCode && inv.vaultId); ok("grupo creado (boveda vacia, sin clave en el servidor)");
  await api("POST", "/pair/accept", { token: ex.token, json: { code: inv.inviteCode } });
  ok("pareja emparejada");

  // --- el cliente 'me' genera la DEK y la reparte sellada (sealed-box) ---
  const dek = cc.newDEK();
  await api("POST", "/vault/keys", { token: me.token, json: { forUserId: me.userId, wrappedDek: cc.seal(dek, meKeys.publicKeyB64) } });
  // me consulta los integrantes y sella la DEK para la clave publica de ex
  const members = (await api("GET", "/vault/members", { token: me.token })).data.members;
  const exMember = members.find(m => m.userId === ex.userId);
  assert.ok(exMember.publicKey && exMember.hasKey === false); ok("'me' ve la clave publica de 'ex' (aun sin DEK)");
  const exSealed = cc.seal(dek, exMember.publicKey);
  await api("POST", "/vault/keys", { token: me.token, json: { forUserId: ex.userId, wrappedDek: exSealed } });
  assert.equal((await api("POST", "/vault/keys", { token: me.token, json: { forUserId: ex.userId, wrappedDek: "otra-clave" } })).status, 409);
  ok("nadie puede pisar la clave de otro integrante");
  assert.equal((await api("POST", "/vault/keys", { token: ex.token, json: { forUserId: ex.userId, wrappedDek: exSealed } })).status, 200);
  ok("cada uno puede reemplazar su propia clave");

  // --- invitaciones caducadas: dejan de servir y se generan nuevas ---
  const other = (await api("POST", "/vaults", { token: me.token, json: { name: "Viejo" } })).data;
  db.prepare("UPDATE invites SET created_at = ? WHERE code = ?").run(Date.now() - 8 * 24 * 3600 * 1000, other.inviteCode);
  assert.equal((await api("POST", "/pair/accept", { token: ex.token, json: { code: other.inviteCode } })).status, 404);
  ok("codigo de invitacion caducado (7 dias) rechazado");
  const fresh = (await api("GET", `/vaults/${other.vaultId}/invite`, { token: me.token })).data;
  assert.ok(fresh.inviteCode && fresh.inviteCode !== other.inviteCode); ok("al pedir el codigo otra vez sale uno nuevo");
  await api("POST", `/vault/destroy?vaultId=${other.vaultId}`, { token: me.token, json: { graceSeconds: 0 } });

  // --- 'ex' obtiene su DEK envuelta y la abre con su clave privada ---
  const exWrapped = (await api("GET", "/vault/key", { token: ex.token })).data.wrappedDek;
  const exDek = cc.open(exWrapped, exKeys.privateKey, exKeys.publicKeyB64);
  assert.ok(exDek.equals(dek)); ok("'ex' deriva la MISMA DEK via sealed-box (sin que el servidor la vea)");

  // --- 'me' cifra una foto localmente y sube SOLO ciphertext ---
  const photo = Buffer.from("PIXELES-DE-UNA-FOTO-INTIMA-DEMO-1234567890");
  const ciphertext = cc.encryptPhoto(dek, photo);
  const up = await api("POST", "/vault/items", { token: me.token, raw: ciphertext });
  assert.equal(up.data.status, "shared"); ok("subida de ciphertext (el servidor no cifra nada)");
  const itemId = up.data.itemId;

  // --- el blob en disco es EXACTAMENTE el ciphertext del cliente y no contiene el plano ---
  const onDisk = fs.readFileSync(path.join(process.env.BLOB_DIR, itemId + ".bin"));
  assert.ok(onDisk.equals(ciphertext)); ok("el servidor guarda el ciphertext tal cual");
  assert.ok(!onDisk.includes(photo)); ok("el contenido en disco no revela el plano");

  // --- cada uno acepta la foto para sí ---
  assert.equal((await api("GET", `/vault/items/${itemId}/content`, { token: me.token })).status, 200); ok("quien la sube la ve sin esperar a nadie");
  assert.equal((await api("GET", `/vault/items/${itemId}/content`, { token: ex.token })).status, 403); ok("quien no la ha aceptado no la recibe");
  const c = await api("POST", `/vault/items/${itemId}/confirm`, { token: ex.token });
  assert.equal(c.data.status, "shared"); ok("al aceptarla, pasa a 'shared' para esa persona");

  // --- 'ex' baja el ciphertext y lo descifra con su DEK -> obtiene la foto ---
  const got = await api("GET", `/vault/items/${itemId}/content`, { token: ex.token });
  assert.equal(got.status, 200);
  const decrypted = cc.decryptPhoto(exDek, got.data);
  assert.ok(decrypted.equals(photo)); ok("'ex' descifra el ciphertext y recupera la foto (E2EE OK)");

  // --- AVISO DE CAPTURA: 'ex' reporta un screenshot → 'me' lo ve ---
  await api("POST", "/vault/screenshot", { token: ex.token });
  const alerts = (await api("GET", "/vault", { token: me.token })).data.alerts;
  assert.ok(alerts.length >= 1 && alerts[0].userId === ex.userId); ok("aviso de captura de pantalla visible para todo el grupo");

  // --- BORRADO SELECTIVO con ventana de gracia + cancelar ---
  const up2 = await api("POST", "/vault/items", { token: ex.token, raw: cc.encryptPhoto(exDek, Buffer.from("SEGUNDA-FOTO")) });
  const item2 = up2.data.itemId;
  const del = await api("DELETE", `/vault/items/${item2}`, { token: me.token });   // gracia 60s por defecto
  assert.equal(del.data.status, "pending_delete"); ok("borrado de una foto: queda en gracia (no se borra al instante)");
  assert.equal((await api("POST", `/vault/items/${item2}/delete/cancel`, { token: ex.token })).status, 403); ok("solo quien borró puede cancelar la foto");
  assert.equal((await api("POST", `/vault/items/${item2}/delete/cancel`, { token: me.token })).data.status, "active"); ok("el iniciador cancela el borrado de la foto");
  // ahora borrado inmediato (grace=0)
  assert.equal((await api("DELETE", `/vault/items/${item2}?graceSeconds=0`, { token: me.token })).data.status, "deleted"); ok("borrado inmediato de una foto (grace=0)");
  const idsAfter = (await api("GET", "/vault", { token: me.token })).data.items.map(i => i.id);
  assert.ok(!idsAfter.includes(item2) && idsAfter.includes(itemId)); ok("la foto borrada desaparece; las demas permanecen");
  assert.ok(!fs.existsSync(path.join(process.env.BLOB_DIR, item2 + ".bin"))); ok("blob de la foto borrada eliminado");

  // --- BORRAR TODAS LAS FOTOS del grupo (manteniendo el grupo), con gracia + cancelar ---
  const cl = await api("POST", "/vault/clear", { token: ex.token });
  assert.equal(cl.data.status, "pending_clear"); ok("borrar todas las fotos: queda en gracia");
  await api("POST", "/vault/clear/cancel", { token: ex.token });
  assert.ok((await api("GET", "/vault", { token: me.token })).data.items.length >= 1); ok("cancelar 'borrar todas' deja las fotos");
  assert.equal((await api("POST", "/vault/clear", { token: me.token, json: { graceSeconds: 0 } })).data.status, "cleared"); ok("borrar todas inmediato vacía el grupo");
  assert.equal((await api("GET", "/vault", { token: me.token })).data.items.length, 0); ok("el grupo queda sin fotos pero sigue existiendo");

  // --- RECUPERACION: 'me' guarda su clave privada envuelta con una frase de recuperacion ---
  const recoverySecret = cc.newRecoverySecret();   // en la app: 12 palabras BIP39
  const meRaw = cc.privateRaw(meKeys.privateKey);
  await api("POST", "/auth/recovery", { token: me.token, json: { wrappedPrivateKey: cc.wrapPrivateKey(meRaw, recoverySecret) } });
  ok("'me' sube su clave privada envuelta con la frase");

  // --- DISPOSITIVO NUEVO: solo con la frase, 'me' restaura su clave privada y reabre la DEK ---
  const wrappedPriv = (await api("GET", "/auth/recovery", { token: me.token })).data.wrappedPrivateKey;
  const restoredRaw = cc.unwrapPrivateKey(wrappedPriv, recoverySecret);
  const restoredKey = cc.importPrivateRaw(restoredRaw);
  const meWrapped = (await api("GET", "/vault/key", { token: me.token })).data.wrappedDek;
  const recoveredDek = cc.open(meWrapped, restoredKey, meKeys.publicKeyB64);
  assert.ok(recoveredDek.equals(dek)); ok("dispositivo nuevo: la frase restaura la clave y reabre la DEK");
  // frase incorrecta no debe funcionar
  let badRecovery = false;
  try { cc.unwrapPrivateKey(wrappedPriv, cc.newRecoverySecret()); } catch { badRecovery = true; }
  assert.ok(badRecovery); ok("una frase incorrecta no abre la clave privada");

  // --- BORRADO UNILATERAL por 'ex' ---
  assert.equal((await api("POST", "/vault/destroy", { token: ex.token, json: { graceSeconds: 0 } })).data.status, "destroyed");
  ok("borrado unilateral ejecutado por un solo integrante");

  // --- 'me' pierde acceso; las DEK envueltas se destruyeron (crypto-shred) ---
  assert.equal((await api("GET", `/vault/items/${itemId}/content`, { token: me.token })).status, 410); ok("el otro pierde acceso inmediatamente");
  assert.equal((await api("GET", "/vault/key", { token: me.token })).status, 410); ok("ya no hay DEK envuelta para nadie");
  const keysLeft = db.prepare("SELECT COUNT(*) c FROM vault_keys").get().c;
  assert.equal(keysLeft, 0); ok("todas las DEK envueltas borradas: contenido irrecuperable");
  assert.ok(!fs.existsSync(path.join(process.env.BLOB_DIR, itemId + ".bin"))); ok("blob borrado del object store");

  // --- NO se cierra sesion: tras borrar todo, los usuarios siguen logueados y sin boveda ---
  const afterDestroy = await api("GET", "/vault", { token: me.token });
  assert.equal(afterDestroy.status, 200); assert.equal(afterDestroy.data.vault, null);
  ok("tras borrar todo: sesion sigue activa y sin boveda (puede crear una nueva)");

  // --- ventana de gracia: borrado diferido cancelable ---
  const m2k = cc.generateKeypair(), e2k = cc.generateKeypair();
  const m2 = await reg({ email: "m2@x.com", password: "pass12345", birthDate: "1991-07-07", publicKey: m2k.publicKeyB64 });
  const e2 = await reg({ email: "e2@x.com", password: "pass67890", birthDate: "1992-09-09", publicKey: e2k.publicKeyB64 });
  const inv2 = (await api("POST", "/vaults", { token: m2.token, json: { name: "G2" } })).data;
  await api("POST", "/pair/accept", { token: e2.token, json: { code: inv2.inviteCode } });
  assert.equal((await api("POST", "/vault/destroy", { token: m2.token, json: { graceSeconds: 60 } })).data.status, "pending_destroy"); ok("borrado diferido (ventana de gracia) programado por m2");
  // El OTRO integrante NO puede cancelar (borrado unilateral).
  assert.equal((await api("POST", "/vault/destroy/cancel", { token: e2.token })).status, 403); ok("el otro integrante NO puede cancelar el borrado");
  // Solo quien lo inició puede cancelar.
  assert.equal((await api("POST", "/vault/destroy/cancel", { token: m2.token })).data.status, "active"); ok("solo el iniciador cancela, dentro de la ventana");

  // --- GRUPO de 3 personas: cada uno ve la foto cuando la acepta ---
  const ks = [0,1,2].map(() => cc.generateKeypair());
  const us = [];
  for (let i = 0; i < 3; i++) us.push(await reg({ email: `g${i}@x.com`, password: "grupo12345", birthDate: "1990-01-01", publicKey: ks[i].publicKeyB64 }));
  const g = (await api("POST", "/vaults", { token: us[0].token, json: { name: "Trío" } })).data;
  await api("POST", "/pair/accept", { token: us[1].token, json: { code: g.inviteCode } });
  await api("POST", "/pair/accept", { token: us[2].token, json: { code: g.inviteCode } });
  const gv = (await api("GET", "/vault", { token: us[0].token })).data;
  assert.equal(gv.vault.memberCount, 3); ok("grupo con 3 integrantes (poliamor/familia/equipo)");
  // c0 reparte la DEK a los 3
  const gdek = cc.newDEK();
  await api("POST", "/vault/keys", { token: us[0].token, json: { forUserId: us[0].userId, wrappedDek: cc.seal(gdek, ks[0].publicKeyB64) } });
  const gmembers = (await api("GET", "/vault/members", { token: us[0].token })).data.members;
  for (const m of gmembers) if (m.userId !== us[0].userId) await api("POST", "/vault/keys", { token: us[0].token, json: { forUserId: m.userId, wrappedDek: cc.seal(gdek, m.publicKey) } });
  // c0 sube una foto; c1 la acepta y la ve aunque c2 no haya entrado
  const gup = await api("POST", "/vault/items", { token: us[0].token, raw: cc.encryptPhoto(gdek, Buffer.from("foto-grupo")) });
  const gid = gup.data.itemId;
  let st = (await api("POST", `/vault/items/${gid}/confirm`, { token: us[1].token })).data;
  assert.equal(st.status, "shared"); assert.equal(st.confirmations, 2);
  assert.equal((await api("GET", `/vault/items/${gid}/content`, { token: us[1].token })).status, 200); ok("con 2 de 3, quien aceptó ya la ve");
  assert.equal((await api("GET", `/vault/items/${gid}/content`, { token: us[2].token })).status, 403);
  const seenBy2 = (await api("GET", "/vault", { token: us[2].token })).data.items.find(i => i.id === gid);
  assert.ok(seenBy2.status === "pending" && !seenBy2.confirmedByMe); ok("quien no aceptó la sigue viendo pendiente");
  st = (await api("POST", `/vault/items/${gid}/confirm`, { token: us[2].token })).data;
  assert.equal(st.status, "shared"); ok("la tercera persona la acepta cuando quiere");
  const gcontent = await api("GET", `/vault/items/${gid}/content`, { token: us[2].token });
  assert.ok(cc.decryptPhoto(gdek, gcontent.data).equals(Buffer.from("foto-grupo"))); ok("cualquier integrante del grupo descifra la foto");

  // --- un grupo de una sola persona se puede usar: su foto se guarda y se abre; quien entra después la acepta ---
  const solo = (await api("POST", "/vaults", { token: us[2].token, json: { name: "Solo" } })).data;
  const sq = "?vaultId=" + solo.vaultId, sdek = cc.newDEK();
  await api("POST", "/vault/keys" + sq, { token: us[2].token, json: { forUserId: us[2].userId, wrappedDek: cc.seal(sdek, ks[2].publicKeyB64) } });
  const sid = (await api("POST", "/vault/items" + sq, { token: us[2].token, raw: cc.encryptPhoto(sdek, Buffer.from("foto-solo")) })).data.itemId;
  const sgot = await api("GET", `/vault/items/${sid}/content` + sq, { token: us[2].token });
  assert.equal(sgot.status, 200); assert.ok(cc.decryptPhoto(sdek, sgot.data).equals(Buffer.from("foto-solo"))); ok("estando solo, tu foto se guarda y se abre");
  await api("POST", "/pair/accept", { token: us[1].token, json: { code: solo.inviteCode } });
  assert.equal((await api("GET", `/vault/items/${sid}/content` + sq, { token: us[1].token })).status, 403);
  await api("POST", `/vault/items/${sid}/confirm` + sq, { token: us[1].token });
  assert.equal((await api("GET", `/vault/items/${sid}/content` + sq, { token: us[1].token })).status, 200); ok("quien entra después ve las fotos anteriores al aceptarlas");

  // --- varios grupos por usuario ---
  await api("POST", "/vaults", { token: us[0].token, json: { name: "Otro grupo" } });
  const myVaults = (await api("GET", "/vaults", { token: us[0].token })).data.vaults;
  assert.ok(myVaults.length === 2); ok("un usuario puede tener varios grupos");

  console.log(`\nTODOS LOS TESTS PASARON (${pass})`);
} catch (e) {
  console.error("\nFALLO:", e.stack || e.message);
  process.exitCode = 1;
} finally {
  server.close();
  fs.rmSync(tmp, { recursive: true, force: true });
}
