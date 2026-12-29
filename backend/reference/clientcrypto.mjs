// clientcrypto.mjs — ESPECIFICACION CANONICA del cripto de cliente E2EE de Bóveda.
//
// Esto NO corre en el servidor (el servidor nunca ve claves). Es:
//   1) la referencia exacta del esquema que deben implementar iOS (CryptoKit) y Android,
//   2) lo que usa el test e2e para simular dos clientes reales.
//
// Esquema (ver docs/E2EE-SPEC.md):
//   - Par de claves X25519 por usuario. La privada nunca sale del dispositivo.
//   - DEK: clave AES-256 por boveda, generada en el cliente.
//   - Sellado de la DEK para una clave publica (sealed-box):
//       ephemeral (e,E) = X25519 keypair efimero
//       shared = X25519(e, R)                      // R = clave publica del destinatario
//       K = HKDF-SHA256(ikm=shared, salt=E||R, info="AppParejas-seal-v1", len=32)
//       sealed = E(32) | iv(12) | tag(16) | AES-256-GCM(K, iv, DEK)
//   - Cifrado de foto con la DEK:
//       blob = iv(12) | tag(16) | AES-256-GCM(DEK, iv, foto)

import crypto from "node:crypto";

const INFO = Buffer.from("AppParejas-seal-v1");

// --- claves ---
export function generateKeypair() {
  const { publicKey, privateKey } = crypto.generateKeyPairSync("x25519");
  const pubJwk = publicKey.export({ format: "jwk" });   // { kty:'OKP', crv:'X25519', x: b64url }
  return { publicKeyB64: b64FromB64url(pubJwk.x), privateKey };
}

function importPublic(b64) {
  return crypto.createPublicKey({
    key: { kty: "OKP", crv: "X25519", x: b64urlFromB64(b64) }, format: "jwk",
  });
}
function rawPublic(keyObject) {
  return Buffer.from(b64urlToBuf(keyObject.export({ format: "jwk" }).x));
}

export function newDEK() { return crypto.randomBytes(32); }

// --- sealed-box ---
export function seal(plaintext, recipientPubB64) {
  const R = importPublic(recipientPubB64);
  const eph = crypto.generateKeyPairSync("x25519");
  const shared = crypto.diffieHellman({ privateKey: eph.privateKey, publicKey: R });
  const E = rawPublic(eph.publicKey);
  const Rraw = Buffer.from(b64urlToBuf(b64urlFromB64(recipientPubB64)));
  const K = Buffer.from(crypto.hkdfSync("sha256", shared, Buffer.concat([E, Rraw]), INFO, 32));
  const iv = Buffer.alloc(12, 0);                 // K es unica por sello (ephemeral) -> iv fijo seguro
  const c = crypto.createCipheriv("aes-256-gcm", K, iv);
  const ct = Buffer.concat([c.update(plaintext), c.final()]);
  return Buffer.concat([E, iv, c.getAuthTag(), ct]).toString("base64");
}

export function open(sealedB64, privateKey, myPubB64) {
  const buf = Buffer.from(sealedB64, "base64");
  const E = buf.subarray(0, 32), iv = buf.subarray(32, 44), tag = buf.subarray(44, 60), ct = buf.subarray(60);
  const Epub = crypto.createPublicKey({ key: { kty: "OKP", crv: "X25519", x: bufToB64url(E) }, format: "jwk" });
  const shared = crypto.diffieHellman({ privateKey, publicKey: Epub });
  const Rraw = Buffer.from(b64urlToBuf(b64urlFromB64(myPubB64)));
  const K = Buffer.from(crypto.hkdfSync("sha256", shared, Buffer.concat([E, Rraw]), INFO, 32));
  const d = crypto.createDecipheriv("aes-256-gcm", K, iv);
  d.setAuthTag(tag);
  return Buffer.concat([d.update(ct), d.final()]);
}

// --- cifrado de foto con la DEK ---
export function encryptPhoto(dek, bytes) {
  const iv = crypto.randomBytes(12);
  const c = crypto.createCipheriv("aes-256-gcm", dek, iv);
  const ct = Buffer.concat([c.update(bytes), c.final()]);
  return Buffer.concat([iv, c.getAuthTag(), ct]);
}
export function decryptPhoto(dek, blob) {
  const iv = blob.subarray(0, 12), tag = blob.subarray(12, 28), ct = blob.subarray(28);
  const d = crypto.createDecipheriv("aes-256-gcm", dek, iv);
  d.setAuthTag(tag);
  return Buffer.concat([d.update(ct), d.final()]);
}

// --- cadena de claves (rotación al sacar a alguien) ---
// wrappedPrev = iv(12) | tag(16) | AES-256-GCM(DEK nueva, iv, DEK anterior de 32 bytes)  → Base64.
export function wrapPrevKey(newDek, prevDek) { return encryptPhoto(newDek, prevDek).toString("base64"); }
export function unwrapPrevKey(dek, wrappedPrevB64) { return decryptPhoto(dek, Buffer.from(wrappedPrevB64, "base64")); }

// =====================================================================
// RECUPERACION: clave privada envuelta con una frase de recuperacion
// =====================================================================
// secreto de recuperacion (16 bytes) -> en las apps se muestra como 12 palabras BIP39.
// wrappingKey = HKDF-SHA256(ikm=secreto, salt="AppParejas-recovery-v1", info="", 32)
// wrappedPrivateKey = iv(12) | tag(16) | AES-256-GCM(wrappingKey, iv, privRaw32)
const RECOVERY_SALT = Buffer.from("AppParejas-recovery-v1");

export function newRecoverySecret() { return crypto.randomBytes(16); }

export function privateRaw(privateKeyObject) {
  return Buffer.from(b64urlToBuf(privateKeyObject.export({ format: "jwk" }).d));
}
// PKCS#8 y no JWK: solo tenemos la parte privada, y desde Node 24 un JWK sin la pública ("x") se rechaza.
const X25519_PKCS8 = Buffer.from("302e020100300506032b656e04220420", "hex");
export function importPrivateRaw(raw) {
  return crypto.createPrivateKey({ key: Buffer.concat([X25519_PKCS8, raw]), format: "der", type: "pkcs8" });
}
function recoveryKey(secret) {
  return Buffer.from(crypto.hkdfSync("sha256", secret, RECOVERY_SALT, Buffer.alloc(0), 32));
}
export function wrapPrivateKey(privRaw, recoverySecret) {
  const K = recoveryKey(recoverySecret);
  const iv = crypto.randomBytes(12);
  const c = crypto.createCipheriv("aes-256-gcm", K, iv);
  const ct = Buffer.concat([c.update(privRaw), c.final()]);
  return Buffer.concat([iv, c.getAuthTag(), ct]).toString("base64");
}
export function unwrapPrivateKey(wrappedB64, recoverySecret) {
  const buf = Buffer.from(wrappedB64, "base64");
  const iv = buf.subarray(0, 12), tag = buf.subarray(12, 28), ct = buf.subarray(28);
  const d = crypto.createDecipheriv("aes-256-gcm", recoveryKey(recoverySecret), iv);
  d.setAuthTag(tag);
  return Buffer.concat([d.update(ct), d.final()]);
}

// =====================================================================
// Clave privada envuelta con la CONTRASEÑA (login en otro dispositivo)
// pwKey = PBKDF2-SHA256(password, salt, 100000, 32);  wrapped = iv|tag|ct (AES-256-GCM)
// =====================================================================
export function newPwSalt() { return crypto.randomBytes(16); }
function pwKey(password, salt) { return crypto.pbkdf2Sync(password, salt, 100000, 32, "sha256"); }
export function wrapWithPassword(privRaw, password, salt) {
  const iv = crypto.randomBytes(12);
  const c = crypto.createCipheriv("aes-256-gcm", pwKey(password, salt), iv);
  const ct = Buffer.concat([c.update(privRaw), c.final()]);
  return Buffer.concat([iv, c.getAuthTag(), ct]).toString("base64");
}
export function unwrapWithPassword(wrappedB64, password, salt) {
  const buf = Buffer.from(wrappedB64, "base64");
  const iv = buf.subarray(0, 12), tag = buf.subarray(12, 28), ct = buf.subarray(28);
  const d = crypto.createDecipheriv("aes-256-gcm", pwKey(password, salt), iv);
  d.setAuthTag(tag);
  return Buffer.concat([d.update(ct), d.final()]);
}

// --- helpers base64 <-> base64url ---
function b64FromB64url(s) { return Buffer.from(s.replace(/-/g, "+").replace(/_/g, "/"), "base64").toString("base64"); }
function b64urlFromB64(s) { return s.replace(/\+/g, "-").replace(/\//g, "_").replace(/=/g, ""); }
function b64urlToBuf(s) { return Buffer.from(s.replace(/-/g, "+").replace(/_/g, "/"), "base64"); }
function bufToB64url(buf) { return buf.toString("base64").replace(/\+/g, "-").replace(/\//g, "_").replace(/=/g, ""); }
