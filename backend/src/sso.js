// sso.js — Verificación de ID tokens de Google y Apple (Sign in with Google / Apple).
// Valida la firma RS256 contra las claves públicas (JWKS) del proveedor, y el iss/aud/exp.
// No requiere SDK: solo se valida el token que el cliente obtuvo del proveedor.

import crypto from "node:crypto";

const PROVIDERS = {
  google: { url: "https://www.googleapis.com/oauth2/v3/certs", iss: ["https://accounts.google.com", "accounts.google.com"] },
  apple:  { url: "https://appleid.apple.com/auth/keys",        iss: ["https://appleid.apple.com"] },
};
const cache = {}; // { provider: { keys, exp } }

async function jwks(provider) {
  const c = cache[provider];
  if (c && c.exp > Date.now()) return c.keys;
  const res = await fetch(PROVIDERS[provider].url);
  const data = await res.json();
  cache[provider] = { keys: data.keys, exp: Date.now() + 3600_000 };
  return data.keys;
}

// Solo para tests: deja en caché unas JWKS de prueba para no salir a la red.
export function primeJwksForTests(provider, keys) {
  if (process.env.NODE_ENV !== "test") throw new Error("solo en tests");
  cache[provider] = { keys, exp: Date.now() + 3600_000 };
}

function b64urlToBuf(s) { return Buffer.from(s.replace(/-/g, "+").replace(/_/g, "/"), "base64"); }
function decodeJSON(s) { return JSON.parse(b64urlToBuf(s).toString("utf8")); }

/**
 * Verifica un ID token. `keysOverride` permite inyectar las JWKS en tests (sin red).
 * Devuelve { email, emailVerified, sub } o lanza si el token es inválido.
 */
export async function verifyIdToken(provider, token, audience, keysOverride) {
  const cfg = PROVIDERS[provider];
  if (!cfg) throw new Error("unknown_provider");
  const parts = (token || "").split(".");
  if (parts.length !== 3) throw new Error("malformed_token");
  const [h, p, s] = parts;
  const header = decodeJSON(h);
  const keys = keysOverride || await jwks(provider);
  const jwk = keys.find(k => k.kid === header.kid) || keys[0];
  if (!jwk) throw new Error("key_not_found");
  const pub = crypto.createPublicKey({ key: jwk, format: "jwk" });
  if (!crypto.verify("RSA-SHA256", Buffer.from(`${h}.${p}`), pub, b64urlToBuf(s)))
    throw new Error("bad_signature");
  const payload = decodeJSON(p);
  if (!cfg.iss.includes(payload.iss)) throw new Error("bad_iss");
  // audience puede ser un client ID o varios (web/ios/android), separados por coma.
  const auds = (Array.isArray(audience) ? audience : String(audience || "").split(",")).map(s => s.trim()).filter(Boolean);
  if (auds.length && !auds.includes(payload.aud)) throw new Error("bad_aud");
  if (payload.exp && payload.exp < Math.floor(Date.now() / 1000)) throw new Error("expired");
  // Solo cuenta como verificado si el proveedor lo dice (Apple lo manda como texto "true").
  return { email: payload.email, emailVerified: payload.email_verified === true || payload.email_verified === "true", sub: payload.sub };
}

// Audiencia esperada (client ID) por proveedor, desde variables de entorno.
export function audienceFor(provider) {
  return provider === "google" ? process.env.GOOGLE_CLIENT_ID
       : provider === "apple"  ? process.env.APPLE_CLIENT_ID : null;
}
