// cryptoweb.js — Cripto E2EE en el navegador con WebCrypto. Implementa docs/E2EE-SPEC.md,
// interoperable con el Node de referencia y con iOS/Android. Funciona también en Node (webcrypto)
// para poder testearlo. Sin dependencias.

import { WORDS } from "./bip39-en.js";

const subtle = globalThis.crypto.subtle;
const SEAL_INFO = new TextEncoder().encode("AppParejas-seal-v1");
const RECOVERY_SALT = new TextEncoder().encode("AppParejas-recovery-v1");

// ---- helpers de bytes/base64 ----
const te = new TextEncoder(), td = new TextDecoder();
export function b64(bytes) { let s = ""; const b = new Uint8Array(bytes); for (const x of b) s += String.fromCharCode(x); return btoa(s); }
export function unb64(str) { const s = atob(str); const u = new Uint8Array(s.length); for (let i = 0; i < s.length; i++) u[i] = s.charCodeAt(i); return u; }
const b64url = s => s.replace(/\+/g, "-").replace(/\//g, "_").replace(/=/g, "");
const unb64url = s => unb64(s.replace(/-/g, "+").replace(/_/g, "/"));
function concat(...arrs) { let n = 0; for (const a of arrs) n += a.length; const out = new Uint8Array(n); let o = 0; for (const a of arrs) { out.set(a, o); o += a.length; } return out; }
function rand(n) { const u = new Uint8Array(n); globalThis.crypto.getRandomValues(u); return u; }

// ---- claves ----
export async function generateKeypair() {
  const kp = await subtle.generateKey({ name: "X25519" }, true, ["deriveBits"]);
  const pubRaw = new Uint8Array(await subtle.exportKey("raw", kp.publicKey));
  const jwk = await subtle.exportKey("jwk", kp.privateKey);
  return { publicKeyB64: b64(pubRaw), privateJwk: jwk };
}
async function importPriv(jwk) { return subtle.importKey("jwk", jwk, { name: "X25519" }, false, ["deriveBits"]); }
async function importPubRaw(raw) { return subtle.importKey("raw", raw, { name: "X25519" }, false, []); }
export function privRawFromJwk(jwk) { return unb64url(jwk.d); }
export function jwkFromRaw(dRaw, pubB64) {
  return { kty: "OKP", crv: "X25519", d: b64url(b64(dRaw)), x: b64url(pubB64), key_ops: ["deriveBits"], ext: true };
}
export function newDEK() { return rand(32); }

// ---- HKDF / AES-GCM ----
async function hkdf(ikm, salt, info, len) {
  const key = await subtle.importKey("raw", ikm, "HKDF", false, ["deriveBits"]);
  const bits = await subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt, info }, key, len * 8);
  return new Uint8Array(bits);
}
async function aesEnc(keyBytes, iv, data) {
  const k = await subtle.importKey("raw", keyBytes, "AES-GCM", false, ["encrypt"]);
  return new Uint8Array(await subtle.encrypt({ name: "AES-GCM", iv, tagLength: 128 }, k, data)); // ct||tag
}
async function aesDec(keyBytes, iv, ctTag) {
  const k = await subtle.importKey("raw", keyBytes, "AES-GCM", false, ["decrypt"]);
  return new Uint8Array(await subtle.decrypt({ name: "AES-GCM", iv, tagLength: 128 }, k, ctTag));
}

// ---- sealed-box: E(32) | iv(12) | tag(16) | ct ----
export async function seal(dek, recipientPubB64) {
  const R = unb64(recipientPubB64);
  const eph = await subtle.generateKey({ name: "X25519" }, true, ["deriveBits"]);
  const E = new Uint8Array(await subtle.exportKey("raw", eph.publicKey));
  const shared = new Uint8Array(await subtle.deriveBits({ name: "X25519", public: await importPubRaw(R) }, eph.privateKey, 256));
  const K = await hkdf(shared, concat(E, R), SEAL_INFO, 32);
  const iv = new Uint8Array(12);
  const ctTag = await aesEnc(K, iv, dek);
  const tag = ctTag.slice(ctTag.length - 16), ct = ctTag.slice(0, ctTag.length - 16);
  return b64(concat(E, iv, tag, ct));
}
export async function open(sealedB64, privateJwk, myPubB64) {
  const buf = unb64(sealedB64);
  const E = buf.slice(0, 32), tag = buf.slice(44, 60), ct = buf.slice(60);
  const priv = await importPriv(privateJwk);
  const shared = new Uint8Array(await subtle.deriveBits({ name: "X25519", public: await importPubRaw(E) }, priv, 256));
  const K = await hkdf(shared, concat(E, unb64(myPubB64)), SEAL_INFO, 32);
  return aesDec(K, new Uint8Array(12), concat(ct, tag));
}

// ---- foto: iv(12) | tag(16) | ct ----
export async function encryptPhoto(dek, bytes) {
  const iv = rand(12);
  const ctTag = await aesEnc(dek, iv, bytes);
  const tag = ctTag.slice(ctTag.length - 16), ct = ctTag.slice(0, ctTag.length - 16);
  return concat(iv, tag, ct);
}
export async function decryptPhoto(dek, blob) {
  const iv = blob.slice(0, 12), tag = blob.slice(12, 28), ct = blob.slice(28);
  return aesDec(dek, iv, concat(ct, tag));
}

// ---- recuperación ----
export function newRecoverySecret() { return rand(16); }
async function recoveryKey(secret) { return hkdf(secret, RECOVERY_SALT, new Uint8Array(0), 32); }
export async function wrapPrivateKey(privRaw, secret) {
  const K = await recoveryKey(secret);
  const iv = rand(12);
  const ctTag = await aesEnc(K, iv, privRaw);
  const tag = ctTag.slice(ctTag.length - 16), ct = ctTag.slice(0, ctTag.length - 16);
  return b64(concat(iv, tag, ct));
}
export async function unwrapPrivateKey(wrappedB64, secret) {
  const buf = unb64(wrappedB64);
  const iv = buf.slice(0, 12), tag = buf.slice(12, 28), ct = buf.slice(28);
  return aesDec(await recoveryKey(secret), iv, concat(ct, tag));
}

// ---- clave privada envuelta con la CONTRASEÑA (login en otro dispositivo) ----
export function newPwSalt() { return rand(16); }
async function pwKey(password, salt) {
  const base = await subtle.importKey("raw", te.encode(password), "PBKDF2", false, ["deriveBits"]);
  const bits = await subtle.deriveBits({ name: "PBKDF2", salt, iterations: 100000, hash: "SHA-256" }, base, 256);
  return new Uint8Array(bits);
}
export async function wrapWithPassword(privRaw, password, salt) {
  const K = await pwKey(password, salt);
  const iv = rand(12);
  const ctTag = await aesEnc(K, iv, privRaw);
  const tag = ctTag.slice(ctTag.length - 16), ct = ctTag.slice(0, ctTag.length - 16);
  return b64(concat(iv, tag, ct));
}
export async function unwrapWithPassword(wrappedB64, password, salt) {
  const buf = unb64(wrappedB64);
  const iv = buf.slice(0, 12), tag = buf.slice(12, 28), ct = buf.slice(28);
  return aesDec(await pwKey(password, salt), iv, concat(ct, tag));
}

// ---- BIP39 (16 bytes -> 12 palabras, con checksum SHA-256) ----
export async function secretToMnemonic(secret) {
  const hash = new Uint8Array(await subtle.digest("SHA-256", secret));
  const ENT = secret.length * 8, CS = ENT / 32;     // 128 -> 4 bits de checksum
  let bits = "";
  for (const b of secret) bits += b.toString(2).padStart(8, "0");
  for (let i = 0; i < CS; i++) bits += ((hash[0] >> (7 - i)) & 1).toString();
  const words = [];
  for (let i = 0; i < bits.length; i += 11) words.push(WORDS[parseInt(bits.slice(i, i + 11), 2)]);
  return words.join(" ");
}
export async function mnemonicToSecret(phrase) {
  const words = phrase.trim().toLowerCase().split(/\s+/);
  let bits = "";
  for (const w of words) {
    const idx = WORDS.indexOf(w);
    if (idx < 0) throw new Error("palabra inválida: " + w);
    bits += idx.toString(2).padStart(11, "0");
  }
  const ENT = Math.floor(bits.length / 33) * 32, CS = ENT / 32;
  const entBits = bits.slice(0, ENT);
  const secret = new Uint8Array(ENT / 8);
  for (let i = 0; i < secret.length; i++) secret[i] = parseInt(entBits.slice(i * 8, i * 8 + 8), 2);
  // validar checksum
  const hash = new Uint8Array(await subtle.digest("SHA-256", secret));
  for (let i = 0; i < CS; i++) {
    if (bits[ENT + i] !== ((hash[0] >> (7 - i)) & 1).toString()) throw new Error("frase inválida (checksum)");
  }
  return secret;
}
