// Recuperar la sesión en un móvil nuevo: un autenticador simulado crea la llave y firma los retos como Google Play Services.
import { codeFor } from "./codes.mjs";
import crypto from "node:crypto"; import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "restaurar-"));
process.env.DB_PATH = path.join(tmp, "t.db"); process.env.BLOB_DIR = path.join(tmp, "b");
process.env.JWT_SECRET = "s"; process.env.NODE_ENV = "test";
const { app } = await import("../src/server.js"); const { db } = await import("../src/db.js");
const { newChallenge } = await import("../src/restore.js");
const srv = app.listen(0); await new Promise(r => srv.once("listening", r));
const base = `http://127.0.0.1:${srv.address().port}`;
async function post(tok, p, json = {}) {
  const headers = { "Content-Type": "application/json" }; if (tok) headers.Authorization = "Bearer " + tok;
  const r = await fetch(base + p, { method: "POST", headers, body: JSON.stringify(json) });
  return { status: r.status, data: await r.json() };
}
let ok = 0; const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); console.log("  ✓ " + n); ok++; };
async function signup(email) {
  await post(null, "/auth/register", { email, password: "pass1234", birthDate: "1990-01-01", publicKey: "cHVi", name: email[0] });
  return (await post(null, "/auth/verify", { email, code: await codeFor(email) })).data;
}

// --- autenticador simulado ---
const sha = (d) => crypto.createHash("sha256").update(d).digest(), u = (b) => Buffer.from(b).toString("base64url");
const head = (type, n) => n < 24 ? Buffer.from([type << 5 | n]) : n < 256 ? Buffer.from([type << 5 | 24, n]) : Buffer.from([type << 5 | 25, n >> 8, n & 255]);
const enc = (v) => typeof v === "number" ? (v >= 0 ? head(0, v) : head(1, -1 - v)) : Buffer.isBuffer(v) ? Buffer.concat([head(2, v.length), v])
  : typeof v === "string" ? Buffer.concat([head(3, Buffer.byteLength(v)), Buffer.from(v)])
  : Buffer.concat([head(5, v.length), ...v.flatMap(([k, x]) => [enc(k), enc(x)])]);
const ORIGIN = "android:apk-key-hash:" + u(sha("firma de la app"));
const client = (type, challenge, origin) => Buffer.from(JSON.stringify({ type, challenge, origin, androidPackageName: "com.boveda.app.apk" }));
function create(opt, { origin = ORIGIN, rp = opt.rp.id } = {}) {
  const kp = crypto.generateKeyPairSync("ec", { namedCurve: "P-256" }), id = crypto.randomBytes(32), j = kp.publicKey.export({ format: "jwk" });
  const cose = enc([[1, 2], [3, -7], [-1, 1], [-2, Buffer.from(j.x, "base64url")], [-3, Buffer.from(j.y, "base64url")]]);
  const auth = Buffer.concat([sha(rp), Buffer.from([0x49, 0, 0, 0, 0]), Buffer.alloc(16), Buffer.from([0, id.length]), id, cose]);
  const key = { id, priv: kp.privateKey, user: opt.user.id };
  return [key, JSON.stringify({ id: u(id), rawId: u(id), type: "public-key", response: { clientDataJSON: u(client("webauthn.create", opt.challenge, origin)),
    attestationObject: u(enc([["fmt", "none"], ["attStmt", []], ["authData", auth]])) } })];
}
function sign(key, opt, { origin = ORIGIN, type = "webauthn.get", rp = opt.rpId, priv = key.priv, user = key.user, flags = 9 } = {}) {
  const auth = Buffer.concat([sha(rp), Buffer.from([flags, 0, 0, 0, 0])]), cd = client(type, opt.challenge, origin);
  return JSON.stringify({ id: u(key.id), rawId: u(key.id), type: "public-key", response: { clientDataJSON: u(cd), authenticatorData: u(auth),
    signature: u(crypto.sign("sha256", Buffer.concat([auth, sha(cd)]), priv)), userHandle: user } });
}
const alta = async (s, restoreId) => {
  const [key, credential] = create((await post(s.token, "/me/restore/options")).data);
  const r = await post(s.token, "/me/restore", { credential, refreshToken: s.refreshToken, restoreId });
  if (r.status !== 200) throw new Error("alta: " + JSON.stringify(r)); return { ...key, restoreId: r.data.restoreId };
};
const reto = async () => (await post(null, "/auth/restore/options")).data;
const entra = async (key, o) => post(null, "/auth/restore", { credential: sign(key, await reto(), o) });

try {
  const ana = await signup("ana@x.com"), beto = await signup("beto@x.com");

  console.log("\nCrear la llave");
  t("sin sesión no se puede", (await post(null, "/me/restore/options")).status === 401);
  const opt = (await post(ana.token, "/me/restore/options")).data;
  t("lo que se guarda Google no lleva el correo", !JSON.stringify(opt).includes("ana@"));
  const [, credential] = create(opt);
  t("con solo el token de acceso, no", (await post(ana.token, "/me/restore", { credential })).status === 403);
  t("con la sesión de otra persona, tampoco", (await post(ana.token, "/me/restore", { credential, refreshToken: beto.refreshToken })).status === 403);
  t("el reto de otra cuenta no vale", (await post(beto.token, "/me/restore", { credential, refreshToken: beto.refreshToken })).status === 400);
  t("un origen que no es una app, no", (await post(ana.token, "/me/restore", { refreshToken: ana.refreshToken,
    credential: create((await post(ana.token, "/me/restore/options")).data, { origin: "https://malo.example" })[1] })).status === 400);
  t("basura, 400 y no 500", (await post(ana.token, "/me/restore", { refreshToken: ana.refreshToken, credential: "{" })).status === 400
    && (await post(ana.token, "/me/restore", { refreshToken: ana.refreshToken })).status === 400);
  let k = await alta(ana);
  t("solo queda la clave pública", Object.keys(db.prepare("SELECT * FROM restore_keys").get()).join() === "id,user_id,public_key,origin,created_at");

  console.log("\nEntrar en el móvil nuevo");
  const r = await entra(k);
  t("devuelve una sesión de la misma cuenta", r.status === 200 && r.data.userId === ana.userId);
  t("la sesión sirve y se puede renovar", (await fetch(base + "/vaults", { headers: { Authorization: "Bearer " + r.data.token } })).status === 200
    && (await post(null, "/auth/refresh", { refreshToken: r.data.refreshToken })).status === 200);
  t("no trae ninguna clave de las fotos", Object.keys(r.data).sort().join() === "expiresIn,refreshToken,restoreId,termsVersion,token,userId");
  t("dice con qué llave se entró, para que el móvil nuevo la sustituya", r.data.restoreId === k.restoreId);
  const una = sign(k, await reto());
  t("una respuesta sirve una sola vez", (await post(null, "/auth/restore", { credential: una })).status === 200 && (await post(null, "/auth/restore", { credential: una })).status === 401);
  t("un reto caducado no", (await post(null, "/auth/restore", { credential: sign(k, { ...await reto(), challenge: newChallenge("get", Date.now() - 3600_000) }) })).status === 401);
  t("un reto inventado no", (await post(null, "/auth/restore", { credential: sign(k, { ...await reto(), challenge: u(crypto.randomBytes(54)) }) })).status === 401);
  t("un reto de crear no sirve para entrar", (await post(null, "/auth/restore", { credential: sign(k, { ...await reto(), challenge: (await post(ana.token, "/me/restore/options")).data.challenge }) })).status === 401);
  const otra = crypto.generateKeyPairSync("ec", { namedCurve: "P-256" }).privateKey;
  t("firmada con otra clave no", (await entra(k, { priv: otra })).status === 401);
  t("desde otra app no", (await entra(k, { origin: "android:apk-key-hash:" + u(sha("otra app")) })).status === 401);
  t("para otro sitio no", (await entra(k, { rp: "malo.example" })).status === 401);
  t("de otro tipo no", (await entra(k, { type: "webauthn.create" })).status === 401);
  t("sin presencia no", (await entra(k, { flags: 8 })).status === 401);
  t("con la cuenta de otro no", (await entra(k, { user: u(beto.userId) })).status === 401);
  t("una llave desconocida no", (await entra({ ...k, id: crypto.randomBytes(32) })).status === 401);
  t("basura, 401 y no 500", (await post(null, "/auth/restore", { credential: "[]" })).status === 401 && (await post(null, "/auth/restore")).status === 401);

  console.log("\nCuándo deja de valer");
  const vieja = k; k = await alta(ana, vieja.restoreId);
  t("al cambiarla por otra", (await entra(vieja)).status === 401 && (await entra(k)).status === 200);
  const deBeto = await alta(beto, k.restoreId);
  t("nadie quita la de otro al cambiar la suya", (await entra(k)).status === 200);
  await post(null, "/auth/logout", { refreshToken: ana.refreshToken, restoreId: k.restoreId });
  t("al cerrar sesión", (await entra(k)).status === 401);
  await post(null, "/auth/password/reset-request", { email: "beto@x.com" });
  await post(null, "/auth/password/reset-confirm", { email: "beto@x.com", code: await codeFor("beto@x.com"), newPassword: "otra-1234" });
  t("al cambiar la contraseña", (await entra(deBeto)).status === 401);
  const b2 = (await post(null, "/auth/login", { email: "beto@x.com", password: "otra-1234" })).data; let kb = await alta(b2);
  db.prepare("UPDATE users SET suspended_at = 1 WHERE id = ?").run(beto.userId);
  t("con la cuenta suspendida", (await entra(kb)).status === 401);
  db.prepare("UPDATE users SET suspended_at = NULL WHERE id = ?").run(beto.userId);
  db.prepare("UPDATE restore_keys SET created_at = 1 WHERE id = ?").run(kb.restoreId);
  t("al año sin usarse la app", (await entra(kb)).status === 401);
  for (let i = 0; i < 11; i++) kb = await alta(b2);
  t("como mucho diez por cuenta", db.prepare("SELECT COUNT(*) c FROM restore_keys WHERE user_id = ?").get(beto.userId).c === 10);
  await post(b2.token, "/auth/delete-account");
  t("al borrar la cuenta no queda ninguna", db.prepare("SELECT COUNT(*) c FROM restore_keys WHERE user_id = ?").get(beto.userId).c === 0);
  console.log(`\n✓ restaurar: ${ok} comprobaciones`); process.exit(0);
} catch (e) { console.error("\n" + (e.stack || e)); process.exit(1); }
