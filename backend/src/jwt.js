// jwt.js — Tokens JWT (HS256) sin dependencias externas, usando node:crypto.
//
// Access token: corto (15 min), stateless, lleva el userId en `sub`.
// Refresh token: largo (30 dias), opaco y aleatorio, guardado HASHEADO en DB para poder revocar.

import crypto from "node:crypto";

const ACCESS_TTL = 15 * 60;            // 15 minutos (segundos)
export const REFRESH_TTL = 30 * 24 * 3600; // 30 dias (segundos)

function secret() {
  return process.env.JWT_SECRET || "dev-jwt-secret-change-me";
}

function b64url(buf) {
  return Buffer.from(buf).toString("base64").replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
function b64urlJSON(obj) { return b64url(JSON.stringify(obj)); }
function fromB64url(str) { return Buffer.from(str.replace(/-/g, "+").replace(/_/g, "/"), "base64"); }

// Firma un access token JWT para un usuario.
export function signAccess(userId) {
  const header = { alg: "HS256", typ: "JWT" };
  const now = Math.floor(Date.now() / 1000);
  const payload = { sub: userId, iat: now, exp: now + ACCESS_TTL };
  const data = `${b64urlJSON(header)}.${b64urlJSON(payload)}`;
  const sig = b64url(crypto.createHmac("sha256", secret()).update(data).digest());
  return `${data}.${sig}`;
}

// Verifica firma y expiracion. Devuelve el userId (sub) o null.
export function verifyAccess(token) {
  if (!token || token.split(".").length !== 3) return null;
  const [h, p, sig] = token.split(".");
  const expected = b64url(crypto.createHmac("sha256", secret()).update(`${h}.${p}`).digest());
  // Comparacion en tiempo constante.
  const a = Buffer.from(sig), b = Buffer.from(expected);
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return null;
  let payload;
  try { payload = JSON.parse(fromB64url(p).toString()); } catch { return null; }
  if (!payload.exp || payload.exp < Math.floor(Date.now() / 1000)) return null; // expirado
  return payload.sub;
}

// Refresh tokens: valor aleatorio que se entrega al cliente; en DB solo guardamos su hash.
export function newRefreshToken() {
  return crypto.randomBytes(32).toString("hex");
}
export function hashRefresh(token) {
  return crypto.createHash("sha256").update(token).digest("hex");
}
