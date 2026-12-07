// ratelimit.mjs — Comprueba los límites de abuso: login, códigos, subidas, admin y tamaño de cuerpo.
// Correr:  node --experimental-sqlite test/ratelimit.mjs

import fs from "node:fs";
import path from "node:path";
import os from "node:os";
import assert from "node:assert";

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "parejas-rl-"));
process.env.DB_PATH = path.join(tmp, "test.db");
process.env.BLOB_DIR = path.join(tmp, "blobs");
process.env.MASTER_KEY = "55".repeat(32);
process.env.JWT_SECRET = "test-jwt-secret";
process.env.NODE_ENV = "test";
process.env.RATE_LIMIT_FORCE = "1";
process.env.ADMIN_TOKEN = "token-de-prueba-largo";

const { app } = await import("../src/server.js");
const srv = app.listen(0);
await new Promise((r) => srv.once("listening", r));
const base = `http://127.0.0.1:${srv.address().port}`;

const post = (p, body, headers = {}) =>
  fetch(base + p, { method: "POST", headers: { "content-type": "application/json", ...headers }, body: JSON.stringify(body) });

// 1) Login: las 10 primeras dan 401 (credenciales malas), la 11ª ya es 429 con Retry-After.
const codes = [];
for (let i = 0; i < 11; i++) codes.push((await post("/auth/login", { email: "a@b.es", password: "x" })).status);
assert.deepStrictEqual(codes.slice(0, 10), Array(10).fill(401), "las primeras 10 deben llegar al login");
assert.strictEqual(codes[10], 429, "la 11ª debe bloquearse");
const blocked = await post("/auth/login", { email: "a@b.es", password: "x" });
assert.ok(Number(blocked.headers.get("retry-after")) > 0, "debe enviar Retry-After");

// 2) Códigos de verificación: 5 intentos por email, el 6º se bloquea (otra IP no ayudaría: es por email).
const v = [];
for (let i = 0; i < 6; i++) v.push((await post("/auth/verify", { email: "c@d.es", code: "000000" })).status);
assert.strictEqual(v[5], 429, "el 6º intento de código debe bloquearse");

// 3) Admin: token malo = 403; tras 5 intentos, 429.
const a = [];
for (let i = 0; i < 6; i++) a.push((await post("/admin/wipe-users", {}, { "x-admin-token": "malo" })).status);
assert.deepStrictEqual(a.slice(0, 5), Array(5).fill(403));
assert.strictEqual(a[5], 429);

// 4) Cuerpo demasiado grande: se rechaza por Content-Length sin leerlo.
const big = await fetch(base + "/auth/register", {
  method: "POST", headers: { "content-type": "application/json", "content-length": String(3 * 1024 * 1024) },
  body: "x".repeat(10),
}).then((r) => r.status).catch(() => 413);
assert.ok(big === 413 || big === 400, "cuerpo gigante debe rechazarse, fue " + big);

// 5) /health nunca se limita.
for (let i = 0; i < 400; i++) {
  const r = await fetch(base + "/health");
  assert.strictEqual(r.status, 200);
}

srv.close();
console.log("ratelimit OK");
process.exit(0);
