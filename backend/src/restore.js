// restore.js — Llave para recuperar la sesión al cambiar de móvil (Restore Credentials de Android, formato WebAuthn).
// Google Play la exige desde abril de 2027. Abre la SESIÓN, nunca las fotos: no lleva la clave privada X25519 ni el
// código de recuperación, así que en el móvil nuevo se sigue pidiendo el código. Aquí solo se guarda la clave pública.
// No usa base de datos: crea retos y comprueba respuestas. Las rutas están en server.js.

import crypto from "node:crypto";

const RP_ID = process.env.RESTORE_RP_ID || "parejas.duckdns.org";   // tiene que ser siempre el mismo
const TTL_MS = 5 * 60 * 1000;                                       // lo que vale un reto
const sha256 = (d) => crypto.createHash("sha256").update(d).digest();
const b64u = (b) => Buffer.from(b).toString("base64url");
const bad = (why) => { throw new Error("restore: " + why); };

// --- Retos: 16 bytes al azar | caducidad | HMAC. Sin guardar los pedidos, para que nadie llene la memoria pidiendo;
// solo se apuntan los ya usados, hasta que caducan. [scope] distingue crear (con la cuenta) de entrar.
const used = new Map();
const mac = (scope, body) => crypto.createHmac("sha256", process.env.JWT_SECRET || "dev-jwt-secret-change-me")
  .update("restore-challenge|" + scope + "|").update(body).digest();
export function newChallenge(scope, at = Date.now()) {
  const body = Buffer.alloc(22);
  crypto.randomFillSync(body, 0, 16); body.writeUIntBE(at + TTL_MS, 16, 6);
  return b64u(Buffer.concat([body, mac(scope, body)]));
}
function spend(challenge, scope) {
  const raw = Buffer.from(challenge, "base64url");
  if (raw.length !== 54 || !crypto.timingSafeEqual(raw.subarray(22), mac(scope, raw.subarray(0, 22)))) bad("reto ajeno");
  const until = raw.readUIntBE(16, 6), id = raw.toString("hex");
  if (until < Date.now()) bad("reto caducado");
  for (const [k, t] of used) if (t < Date.now()) used.delete(k);
  if (used.has(id)) bad("reto repetido");
  used.set(id, until);
}

// --- Lo que se le pasa al móvil. El nombre no lleva el correo: lo guarda Google Play Services.
export const createOptions = (userId) => ({
  challenge: newChallenge("create|" + userId),
  rp: { id: RP_ID, name: "Bóveda" },
  user: { id: b64u(userId), name: "Bóveda", displayName: "Bóveda" },
  pubKeyCredParams: [{ type: "public-key", alg: -7 }],
  authenticatorSelection: { requireResidentKey: true, residentKey: "required", userVerification: "discouraged" },
  attestation: "none",
});
export const getOptions = () => ({ challenge: newChallenge("get"), rpId: RP_ID, allowCredentials: [], userVerification: "discouraged" });

// --- CBOR, lo justo para la respuesta de alta: enteros, bytes, texto, listas y mapas.
function cbor(buf) {
  let i = 0;
  const take = (n) => { if (i + n > buf.length) bad("cbor cortado"); i += n; return buf.subarray(i - n, i); };
  const read = (depth) => {
    if (depth > 6) bad("cbor demasiado hondo");
    const b = take(1)[0], type = b >> 5, low = b & 31;
    const n = low < 24 ? low : low === 24 ? take(1)[0] : low === 25 ? take(2).readUInt16BE() : low === 26 ? take(4).readUInt32BE() : bad("cbor");
    if (type === 0) return n;
    if (type === 1) return -1 - n;
    if (type === 2) return take(n);
    if (type === 3) return take(n).toString();
    if (type === 4) { const l = []; for (let k = 0; k < n; k++) l.push(read(depth + 1)); return l; }
    if (type === 5) { const m = new Map(); for (let k = 0; k < n; k++) m.set(read(depth + 1), read(depth + 1)); return m; }
    bad("cbor");
  };
  return read(0);
}

const bytes = (v) => typeof v === "string" ? Buffer.from(v, "base64url") : bad("falta un campo");
function clientData(raw, type, scope) {
  const c = JSON.parse(raw.toString("utf8"));
  if (c.type !== type) bad("tipo");
  if (typeof c.origin !== "string" || !/^android:apk-key-hash:[\w-]{43}$/.test(c.origin)) bad("origen");
  spend(String(c.challenge), scope);
  return c;
}
function checkAuthData(a) {
  if (a.length < 37 || !a.subarray(0, 32).equals(sha256(RP_ID))) bad("rp");
  if (!(a[32] & 1)) bad("sin presencia");
}

/** Alta. Devuelve { id, publicKey (SPKI en base64), origin } o lanza. */
export function verifyCreate(json, userId) {
  const { response } = JSON.parse(json);
  const { origin } = clientData(bytes(response.clientDataJSON), "webauthn.create", "create|" + userId);
  const a = cbor(bytes(response.attestationObject)).get("authData");
  if (!Buffer.isBuffer(a)) bad("authData");
  checkAuthData(a);
  if (!(a[32] & 0x40) || a.length < 55) bad("sin clave");
  const n = a.readUInt16BE(53), id = a.subarray(55, 55 + n);
  if (!n || n > 1023 || id.length !== n) bad("id");
  const k = cbor(a.subarray(55 + n));                          // COSE: 1=EC2, 3=ES256, -1=P-256, -2=x, -3=y
  if (k.get(1) !== 2 || k.get(3) !== -7 || k.get(-1) !== 1) bad("algoritmo");
  const pub = crypto.createPublicKey({ format: "jwk", key: { kty: "EC", crv: "P-256", x: b64u(k.get(-2)), y: b64u(k.get(-3)) } });
  return { id: b64u(id), publicKey: pub.export({ type: "spki", format: "der" }).toString("base64"), origin };
}

/** El id de la llave con la que se quiere entrar (sin comprobar nada todavía). */
export const credentialId = (json) => b64u(bytes(JSON.parse(json).id));

/** Entrada: comprueba la firma con la llave guardada { public_key, origin, user_id }. Lanza si algo no cuadra. */
export function verifyGet(json, key) {
  const { response } = JSON.parse(json);
  const raw = bytes(response.clientDataJSON), a = bytes(response.authenticatorData);
  const pub = crypto.createPublicKey({ key: Buffer.from(key.public_key, "base64"), format: "der", type: "spki" });
  if (!crypto.verify("sha256", Buffer.concat([a, sha256(raw)]), pub, bytes(response.signature))) bad("firma");
  checkAuthData(a);
  const { origin } = clientData(raw, "webauthn.get", "get");
  if (origin !== key.origin) bad("otra app");                  // la misma app, con la misma firma, que la dio de alta
  if (response.userHandle && bytes(response.userHandle).toString() !== key.user_id) bad("otra cuenta");
}
