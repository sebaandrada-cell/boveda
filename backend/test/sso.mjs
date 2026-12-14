// sso.mjs — Valida la verificación de ID tokens (Google/Apple) sin red: genera una clave RSA,
// firma un token de prueba y comprueba que verifyIdToken lo acepta y rechaza los inválidos.
// Correr:  node test/sso.mjs

import crypto from "node:crypto";
import assert from "node:assert";
import { verifyIdToken } from "../src/sso.js";

let pass = 0; const ok = n => { console.log("  ✓ " + n); pass++; };
const b64url = b => Buffer.from(b).toString("base64").replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");

// Clave RSA de prueba + su JWKS (lo que normalmente publica el proveedor).
const { publicKey, privateKey } = crypto.generateKeyPairSync("rsa", { modulusLength: 2048 });
const jwk = publicKey.export({ format: "jwk" }); jwk.kid = "testkid"; jwk.alg = "RS256"; jwk.use = "sig";
const KEYS = [jwk];

function makeToken(payload, kid = "testkid") {
  const h = b64url(JSON.stringify({ alg: "RS256", kid, typ: "JWT" }));
  const p = b64url(JSON.stringify(payload));
  const sig = b64url(crypto.sign("RSA-SHA256", Buffer.from(`${h}.${p}`), privateKey));
  return `${h}.${p}.${sig}`;
}

try {
  console.log("SSO (verificación de ID token)\n");
  const now = Math.floor(Date.now() / 1000);
  const base = { iss: "https://accounts.google.com", aud: "mi-client-id", email: "user@gmail.com", email_verified: true, exp: now + 3600 };

  const r = await verifyIdToken("google", makeToken(base), "mi-client-id", KEYS);
  assert.equal(r.email, "user@gmail.com"); assert.equal(r.emailVerified, true); ok("token válido aceptado, email extraído");
  for (const [v, exp] of [[undefined, false], [false, false], ["false", false], ["true", true]]) {
    const { email_verified, ...sin } = base;
    const t = await verifyIdToken("google", makeToken(v === undefined ? sin : { ...base, email_verified: v }), "mi-client-id", KEYS);
    assert.equal(t.emailVerified, exp);
  }
  ok("email_verified ausente o falso no cuenta como verificado");

  // firma adulterada
  let bad = false;
  try { await verifyIdToken("google", makeToken(base).slice(0, -3) + "xyz", "mi-client-id", KEYS); } catch { bad = true; }
  assert.ok(bad); ok("firma inválida rechazada");

  // audiencia equivocada (token de otra app)
  bad = false;
  try { await verifyIdToken("google", makeToken(base), "OTRO-client-id", KEYS); } catch { bad = true; }
  assert.ok(bad); ok("audiencia (client ID) equivocada rechazada");

  // emisor equivocado
  bad = false;
  try { await verifyIdToken("google", makeToken({ ...base, iss: "https://evil.com" }), "mi-client-id", KEYS); } catch { bad = true; }
  assert.ok(bad); ok("emisor (iss) equivocado rechazado");

  // expirado
  bad = false;
  try { await verifyIdToken("google", makeToken({ ...base, exp: now - 10 }), "mi-client-id", KEYS); } catch { bad = true; }
  assert.ok(bad); ok("token expirado rechazado");

  // Apple iss
  const apple = await verifyIdToken("apple", makeToken({ ...base, iss: "https://appleid.apple.com" }), "mi-client-id", KEYS);
  assert.equal(apple.email, "user@gmail.com"); ok("token de Apple (iss correcto) aceptado");

  console.log(`\nSSO OK (${pass})`);
} catch (e) { console.error("\nFALLO:", e.stack || e.message); process.exitCode = 1; }
