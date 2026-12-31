// server.js — API de Bóveda (modo E2EE puro).
//
// El servidor NUNCA puede descifrar el contenido:
//   - Solo almacena y mueve ciphertext (las fotos llegan ya cifradas por el cliente).
//   - La DEK de cada boveda se guarda envuelta (sealed-box) con la clave publica de cada
//     integrante. El servidor no tiene ninguna clave privada.
//
// Flujo:
//   register (+ clave publica) -> pair (invite/accept) -> el cliente reparte la DEK envuelta ->
//   upload (ciphertext) -> confirm (ambos) -> content (ciphertext, descifra el cliente) ->
//   destroy (borra las DEK envueltas + blobs = crypto-shred irreversible).
//   Sacar a alguien o salir -> el grupo rota la DEK (POST /vault/rotate) antes de aceptar fotos nuevas.

import express from "express";
import crypto from "node:crypto";
import os from "node:os";
import fs from "node:fs";
import http from "node:http";
import https from "node:https";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { db } from "./db.js";
import { putBlob, getBlob, deleteBlob } from "./store.js";
import { randomId } from "./crypto.js";
import {
  signAccess, verifyAccess, newRefreshToken, hashRefresh, REFRESH_TTL,
} from "./jwt.js";
import { sendCode, sendAccountExists, sendSignupCancelled, sendReport, smtpConfigured } from "./mailer.js";
import { pickLang } from "./lang.js";
import { verifyIdToken, audienceFor } from "./sso.js";
import * as restore from "./restore.js";
import { limit, byEmail, byUser, sameSecret, bodyGuard } from "./ratelimit.js";

const app = express();

// Detrás de un proxy (Caddy, Fly) la IP real llega en X-Forwarded-For. Solo se confía en proxies de red
// privada o loopback, así que un cliente de internet no puede falsear su IP. TRUST_PROXY lo sobrescribe
// (número de saltos, lista de IPs o "false").
const TP = process.env.TRUST_PROXY;
app.set("trust proxy", TP === undefined ? "loopback, linklocal, uniquelocal" : (TP === "false" ? false : (/^\d+$/.test(TP) ? Number(TP) : TP)));

// Log de peticiones (diagnóstico): método, ruta SIN query y código. Los códigos de invitación que
// viajan en la ruta se enmascaran para que no queden en los logs.
app.use((req, res, next) => {
  const t0 = Date.now();
  res.on("finish", () => {
    const route = req.path.replace(/^(\/pair\/invite-key\/).+$/, "$1:code");
    console.log(`${req.method} ${route} → ${res.statusCode} (${Date.now() - t0}ms)`);
  });
  next();
});

// Límites de abuso (ver ratelimit.js). Todos configurables por entorno.
const MAX_JSON_BYTES = 2 * 1024 * 1024;
const MAX_UPLOAD_BYTES = Number(process.env.MAX_UPLOAD_BYTES || 15 * 1024 * 1024);
const MAX_THUMB_BYTES = 256 * 1024;
const MAX_ITEMS_PER_VAULT = Number(process.env.MAX_ITEMS_PER_VAULT || 1000);
const MIN = 60_000, HOUR = 60 * MIN;
// Tope general por IP (todo menos /health).
app.use((req, res, next) => req.path === "/health" ? next()
  : limit({ name: "global", windowMs: MIN, max: Number(process.env.RL_GLOBAL_PER_MIN || 300) })(req, res, next));
// Cuerpo: rechazo temprano por Content-Length, antes de leerlo.
app.use(bodyGuard((req) => req.path === "/vault/items" ? MAX_UPLOAD_BYTES
  : /^\/vault\/items\/[^/]+\/thumb$/.test(req.path) ? MAX_THUMB_BYTES : MAX_JSON_BYTES));

app.use(express.json({ limit: MAX_JSON_BYTES }));
// Recibe la foto YA CIFRADA (ciphertext) en el body. En produccion: multipart/upload resumible.
app.use(express.raw({ type: "application/octet-stream", limit: MAX_UPLOAD_BYTES }));

// Campos del cuerpo JSON que la API solo acepta como texto. Se rechaza cualquier otro tipo aquí,
// antes de las rutas, para que no llegue a SQLite ni al hash de la contraseña.
const STRING_FIELDS = ["email", "password", "newPassword", "code", "birthDate", "name", "lang", "publicKey",
  "provider", "idToken", "refreshToken", "wrappedPrivateKey", "wrappedDek", "wrappedKey", "prevWrapped",
  "forUserId", "vaultId", "token", "version", "userId", "itemId", "reason", "details", "credential", "restoreId"];
app.use((req, res, next) => {
  const b = req.body;
  if (b && typeof b === "object" && !Buffer.isBuffer(b)) {
    for (const k of STRING_FIELDS)
      if (b[k] !== undefined && b[k] !== null && typeof b[k] !== "string")
        return res.status(400).json({ error: "invalid_field", field: k });
  }
  next();
});
// Pasa las promesas rechazadas de los handlers async (Express 5 ya lo hace; esto no depende de ello) al
// manejador de errores del final en lugar de dejar que tiren el proceso.
const wrap = (fn) => (req, res, next) => Promise.resolve(fn(req, res, next)).catch(next);

// Autenticación: por IP y también por email, para frenar fuerza bruta repartida entre IPs.
app.use("/auth/login", limit({ name: "login-ip", windowMs: 15 * MIN, max: 10 }),
                       limit({ name: "login-email", windowMs: 15 * MIN, max: 10, key: byEmail }));
app.use("/auth/register", limit({ name: "register", windowMs: HOUR, max: 5 }),
                          limit({ name: "register-email", windowMs: HOUR, max: 5, key: byEmail }));
// Códigos de 6 dígitos: sin límite se adivinan; con estos topes no.
for (const p of ["/auth/verify", "/auth/password/reset-confirm", "/auth/delete-confirm"])
  app.use(p, limit({ name: p + "-ip", windowMs: 15 * MIN, max: 10 }),
             limit({ name: p + "-email", windowMs: 15 * MIN, max: 5, key: byEmail }));
// Rutas que envían correo: evitan usar el servidor para inundar un buzón ajeno.
for (const p of ["/auth/resend", "/auth/password/reset-request", "/auth/delete-request"])
  app.use(p, limit({ name: p + "-ip", windowMs: HOUR, max: 10 }),
             limit({ name: p + "-email", windowMs: HOUR, max: 3, key: byEmail }));
app.use("/auth/sso", limit({ name: "sso", windowMs: 15 * MIN, max: 20 }));
app.use("/auth/restore", limit({ name: "restore", windowMs: 15 * MIN, max: 40 }));   // cada entrada son dos peticiones
app.use("/admin", limit({ name: "admin", windowMs: 15 * MIN, max: 5 }));
// Unirse a un grupo: el código corto se podría adivinar probando; con estos topes no sale a cuenta.
app.use("/pair/", limit({ name: "pair-ip", windowMs: 15 * MIN, max: Number(process.env.RL_PAIR_PER_15MIN || 30) }));

// Cliente web (mismo origen que la API → sin CORS). Servido en http://localhost:PORT/
// En producción NO se sirve (decisión de Sebastián, 7/12/2026): descifra fotos en el
// navegador y no tiene CSP, así que un XSS las expondría. Allí solo quedan las páginas
// legales (rutas de abajo) y la raíz redirige a la web pública de Bóveda.
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const WEB_CLIENT = process.env.NODE_ENV !== "production" || process.env.SERVE_WEB_CLIENT === "1";
const PUBLIC_SITE = process.env.PUBLIC_SITE_URL || "https://sebaandrada-cell.github.io/boveda-web/";
if (WEB_CLIENT) {
  app.use(express.static(path.join(__dirname, "..", "public")));
} else {
  app.get("/", (_req, res) => res.redirect(302, PUBLIC_SITE));
}

// Política de privacidad (URL pública requerida por Google Play / App Store).
// Disponible en /privacidad (además de /privacidad.html que ya sirve el estático).
app.get("/privacidad", (req, res) => {
  res.sendFile(path.join(__dirname, "..", "public", "privacidad.html"));
});

// Términos de uso: se aceptan en la app antes de poder crear grupos o subir fotos.
for (const [route, file] of [["/terminos", "terminos.html"], ["/terms", "terms.html"]])
  app.get(route, (_req, res) => res.sendFile(path.join(__dirname, "..", "public", file)));

// Versiones en inglés de las políticas (la app y la web eligen idioma).
app.get("/privacy", (req, res) => {
  res.sendFile(path.join(__dirname, "..", "public", "privacy.html"));
});
app.get("/cookies-en", (req, res) => {
  res.sendFile(path.join(__dirname, "..", "public", "cookies-en.html"));
});

// Política de cookies / almacenamiento local.
app.get("/cookies", (req, res) => {
  res.sendFile(path.join(__dirname, "..", "public", "cookies.html"));
});

// Borrar la cuenta desde la web, sin tener la app instalada (Google Play exige un enlace así).
// La página solo carga lo suyo y no se puede incrustar en otra.
for (const [route, file] of [["/borrar-cuenta", "borrar-cuenta.html"], ["/delete-account", "delete-account.html"], ["/delete-account.js", "delete-account.js"]])
  app.get(route, (_req, res) => {
    res.set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
    res.set("Referrer-Policy", "no-referrer");
    res.sendFile(path.join(__dirname, "..", "public", file));
  });

const now = () => Date.now();

// ---------- middleware de auth (verifica el JWT de acceso) ----------
function auth(req, res, next) {
  const h = req.headers.authorization || "";
  const token = h.startsWith("Bearer ") ? h.slice(7) : null;
  if (!token) return res.status(401).json({ error: "missing_token" });
  const userId = verifyAccess(token);   // valida firma + expiracion (stateless)
  if (!userId) return res.status(401).json({ error: "invalid_or_expired_token" });
  const user = db.prepare("SELECT * FROM users WHERE id = ?").get(userId);
  if (!user) return res.status(401).json({ error: "user_not_found" });
  if (user.suspended_at) return res.status(401).json({ error: "account_suspended" });
  req.user = user;
  next();
}

// ---- contraseña (autenticacion): hash scrypt "salt:hash" ----
function hashPassword(password) {
  const salt = crypto.randomBytes(16).toString("hex");
  const hash = crypto.scryptSync(password, salt, 64).toString("hex");
  return `${salt}:${hash}`;
}
function verifyPassword(password, stored) {
  if (!stored) return false;
  const [salt, hash] = stored.split(":");
  const calc = crypto.scryptSync(password, salt, 64);
  const a = Buffer.from(hash, "hex");
  return a.length === calc.length && crypto.timingSafeEqual(a, calc);
}

function issueTokens(userId) {
  const refresh = newRefreshToken();
  const expires = Math.floor(Date.now() / 1000) + REFRESH_TTL;
  db.prepare("INSERT INTO refresh_tokens (token_hash,user_id,expires_at,created_at) VALUES (?,?,?,?)")
    .run(hashRefresh(refresh), userId, expires, Date.now());
  return { token: signAccess(userId), refreshToken: refresh, expiresIn: 900 };
}

// Cierra las sesiones de una cuenta, sus avisos y sus llaves para recuperar la sesión, en todos sus móviles.
function closeSessions(userId) {
  db.prepare("DELETE FROM refresh_tokens WHERE user_id = ?").run(userId);
  db.prepare("DELETE FROM news_tokens WHERE user_id = ?").run(userId);
  db.prepare("DELETE FROM restore_keys WHERE user_id = ?").run(userId);
}

// Limites: hasta 5 integrantes por grupo, hasta 5 grupos por usuario.
const MAX_MEMBERS = Number(process.env.MAX_MEMBERS || 5);
const MAX_VAULTS = Number(process.env.MAX_VAULTS || 5);
// Los códigos de invitación caducan: uno filtrado o adivinado deja de servir pasado este plazo.
const INVITE_TTL_MS = Number(process.env.INVITE_TTL_DAYS || 7) * 24 * 60 * 60 * 1000;
const inviteExpired = (inv) => !inv || inv.created_at + INVITE_TTL_MS <= Date.now();
// Invitación válida por código (null si no existe o caducó; las caducadas se borran).
function liveInvite(code) {
  const inv = db.prepare("SELECT * FROM invites WHERE code = ?").get(String(code || "").toUpperCase());
  if (!inv) return null;
  if (inviteExpired(inv)) { db.prepare("DELETE FROM invites WHERE code = ?").run(inv.code); return null; }
  return inv;
}

// Todas las bovedas (grupos) del usuario, aplicando borrados diferidos vencidos.
function vaultsOf(userId) {
  const rows = db.prepare(`
    SELECT v.* FROM vaults v JOIN vault_members m ON m.vault_id = v.id
    WHERE m.user_id = ? ORDER BY v.created_at
  `).all(userId);
  for (const row of rows) {
    if (row.status === "pending_destroy" && row.destroy_at && row.destroy_at <= now()) {
      executeDestroy(row.id, row.destroyed_by);
    }
  }
  // Releer (algunos pudieron destruirse y perder la membresia).
  return db.prepare(`
    SELECT v.* FROM vaults v JOIN vault_members m ON m.vault_id = v.id
    WHERE m.user_id = ? ORDER BY v.created_at
  `).all(userId);
}

// Boveda en contexto: por vaultId (query o body) verificando membresia; si el usuario
// tiene una sola, se usa esa (compat con clientes que aun no mandan vaultId).
function currentVault(req) {
  const vid = (req.query && req.query.vaultId) || (req.body && req.body.vaultId);
  const mine = vaultsOf(req.user.id);
  if (vid) return mine.find(v => v.id === vid) || null;
  return mine.length === 1 ? mine[0] : null;
}

// Nombre visible: se recorta y se limita a 40 caracteres. Vacío => null (cuenta sin nombre).
function cleanName(n) {
  const v = String(n ?? "").replace(/\s+/g, " ").trim().slice(0, 40);
  return v || null;
}
function membersOf(vaultId) {
  return db.prepare("SELECT user_id FROM vault_members WHERE vault_id = ?")
    .all(vaultId).map(r => r.user_id);
}
function vaultCountOf(userId) {
  return db.prepare("SELECT COUNT(*) c FROM vault_members WHERE user_id = ?").get(userId).c;
}

// ---------- borrado diferido: quién puede cancelarlo ----------
// Un borrado en marcha lo cancela solo quien lo pidió. Si otra persona del grupo pide lo mismo antes de que
// venza, queda pedido por varios y ya nadie puede cancelarlo: cada cual tiene derecho a que se borre. Repetir
// la petición nunca alarga el plazo; como mucho lo adelanta.
const SEVERAL = "varios";   // no coincide con ningún id de usuario (son hexadecimales)
function mergeDeletion(currentAt, currentBy, userId, at) {
  if (currentAt == null) return { at, by: userId };
  return { at: Math.min(currentAt, at), by: currentBy === userId ? userId : SEVERAL };
}

// ---------- crypto-shredding: el borrado real ----------
// Los archivos de una foto: la foto y su miniatura, si tiene.
function deleteBlobs(item) {
  deleteBlob(item.blob_path);
  if (item.thumb_path) deleteBlob(item.thumb_path);
}

function executeDestroy(vaultId, byUserId) {
  for (const it of db.prepare("SELECT * FROM items WHERE vault_id = ?").all(vaultId)) {
    deleteBlobs(it);
    db.prepare("DELETE FROM item_confirmations WHERE item_id = ?").run(it.id);
  }
  db.prepare("DELETE FROM items WHERE vault_id = ?").run(vaultId);
  // Destruir TODAS las DEK envueltas: sin ellas, ningun cliente puede derivar la DEK.
  // Aunque sobreviva un blob en un backup, queda matematicamente ilegible.
  db.prepare("DELETE FROM vault_keys WHERE vault_id = ?").run(vaultId);
  db.prepare("DELETE FROM vault_key_chain WHERE vault_id = ?").run(vaultId);
  db.prepare("DELETE FROM vault_events WHERE vault_id = ?").run(vaultId);
  db.prepare(`UPDATE vaults SET status='destroyed', destroyed_by=?, destroy_at=NULL WHERE id=?`)
    .run(byUserId, vaultId);
  // Liberar a ambos integrantes para que puedan crear una bóveda nueva SIN cerrar sesión.
  db.prepare("DELETE FROM vault_members WHERE vault_id = ?").run(vaultId);
  db.prepare("DELETE FROM invites WHERE vault_id = ?").run(vaultId);
}

// Borra un grupo que se quedó sin nadie: fotos (blobs), claves, invitaciones y la fila del grupo.
function purgeVault(vaultId) {
  for (const it of db.prepare("SELECT * FROM items WHERE vault_id = ?").all(vaultId)) {
    deleteBlobs(it);
    db.prepare("DELETE FROM item_confirmations WHERE item_id = ?").run(it.id);
  }
  for (const t of ["items", "vault_keys", "vault_key_chain", "vault_events", "invites", "screenshot_alerts"])
    db.prepare(`DELETE FROM ${t} WHERE vault_id = ?`).run(vaultId);
  db.prepare("DELETE FROM vaults WHERE id = ?").run(vaultId);
}

// ---------- sacar a alguien / salir del grupo ----------
// Quién puede sacar a otro integrante. Hoy, cualquiera del grupo: todos son iguales y cualquiera ya
// puede borrar el grupo entero. Queda registrado y lo ve todo el grupo (vault_events).
function canRemove(_vault, _actorId, _targetId) { return true; }

// La versión de la DEK que dice usar el cliente. Las apps viejas no la mandan: solo se les acepta
// mientras el grupo no haya rotado nunca la clave (versión 0).
function keyVersionMatches(v, provided) {
  if (provided === undefined || provided === null || provided === "") return (v.key_version || 0) === 0;
  return Number(provided) === (v.key_version || 0);
}

// Saca a un integrante (lo saquen o se vaya). Pierde su DEK envuelta y el acceso al servidor; sus
// confirmaciones se borran; los códigos de invitación del grupo dejan de valer (su blob lleva la DEK que
// esa persona conoce). El grupo queda pendiente de rotar la DEK: hasta que un integrante con la clave
// la rote (POST /vault/rotate) no se aceptan fotos nuevas, así nada nuevo se cifra con una clave que
// la persona que se fue tiene. Con deletePhotos se borran también las fotos que subió: ya no podría
// borrarlas ella. Devuelve true si el grupo quedó vacío y se borró.
function dropMember(vaultId, userId, actorId, kind, deletePhotos) {
  const name = db.prepare("SELECT display_name FROM users WHERE id = ?").get(userId)?.display_name ?? null;
  db.exec("BEGIN");
  let empty = false, gone = [];
  try {
    if (deletePhotos) {
      gone = db.prepare("SELECT id, blob_path, thumb_path FROM items WHERE vault_id = ? AND uploader = ?").all(vaultId, userId);
      for (const it of gone) db.prepare("DELETE FROM item_confirmations WHERE item_id = ?").run(it.id);
      db.prepare("DELETE FROM items WHERE vault_id = ? AND uploader = ?").run(vaultId, userId);
    }
    db.prepare("DELETE FROM vault_members WHERE vault_id = ? AND user_id = ?").run(vaultId, userId);
    db.prepare("DELETE FROM vault_keys WHERE vault_id = ? AND user_id = ?").run(vaultId, userId);
    db.prepare("DELETE FROM item_confirmations WHERE user_id = ? AND item_id IN (SELECT id FROM items WHERE vault_id = ?)")
      .run(userId, vaultId);
    db.prepare("DELETE FROM invites WHERE vault_id = ?").run(vaultId);
    const left = membersOf(vaultId);
    if (left.length === 0) {
      empty = true;
    } else {
      db.prepare("UPDATE vaults SET rekey_needed = 1 WHERE id = ?").run(vaultId);
      db.prepare("INSERT INTO vault_events (vault_id,kind,actor,target,target_name,created_at) VALUES (?,?,?,?,?,?)")
        .run(vaultId, kind, actorId, userId, name, now());
    }
    db.exec("COMMIT");
  } catch (e) { db.exec("ROLLBACK"); throw e; }
  for (const it of gone) deleteBlobs(it);   // con la transacción ya cerrada
  if (empty) purgeVault(vaultId);
  return empty;
}

// =====================================================================
// AUTH
// =====================================================================
// Calcula la edad (años completos) a partir de una fecha YYYY-MM-DD.
function ageFromDOB(dob) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dob || "");
  if (!m) return null;
  const b = new Date(Date.UTC(+m[1], +m[2] - 1, +m[3]));
  if (isNaN(b.getTime())) return null;
  const t = new Date();
  let age = t.getUTCFullYear() - b.getUTCFullYear();
  const md = t.getUTCMonth() - b.getUTCMonth() || t.getUTCDate() - b.getUTCDate();
  if (md < 0) age--;
  return age;
}

// Los correos se guardan en minúsculas. Las cuentas antiguas pueden tener mayúsculas: se encuentran igual, y si
// hubiera dos que solo se distinguen en eso, gana la que coincide exactamente y después la verificada.
// Los correos se mandan siempre a la dirección guardada (user.email), nunca a la que llega en la petición.
const normEmail = (e) => String(e || "").trim().toLowerCase();
function userByEmail(raw) {
  const exact = String(raw || "").trim(), norm = normEmail(raw);
  if (!norm) return undefined;
  return db.prepare(`SELECT * FROM users WHERE email = ? OR lower(email) = ?
                     ORDER BY (email = ?) DESC, email_verified DESC, created_at LIMIT 1`).get(exact, norm, exact);
}
// Hash de relleno: con un correo sin cuenta se hace el mismo trabajo que con uno que sí la tiene.
const DUMMY_HASH = hashPassword(crypto.randomBytes(16).toString("hex"));
// Correos de fondo: la respuesta no espera al envío, para que el tiempo no diga si el correo tiene cuenta.
const mailLater = (user, p) => { p.catch(e => console.error(`✗ Correo no enviado (cuenta ${user.id}): ${e.message}`)); };

function newVerifyCode() { return String(crypto.randomInt(100000, 1000000)); } // 6 dígitos (CSPRNG)
const VERIFY_TTL_MS = 15 * 60 * 1000;

// Un código deja de valer al quinto intento fallido: hay que pedir otro. La cuenta se lleva en memoria (una sola
// instancia, como ratelimit.js) y va con el código, así que uno nuevo empieza de cero.
const MAX_CODE_FAILS = 5;
const codeFails = new Map();   // "cuenta|columna|código" -> fallos
function codeMatches(user, column, given) {
  const code = user?.[column];
  if (!code) return false;
  const k = `${user.id}|${column}|${code}`;
  if (code === String(given || "").trim()) { codeFails.delete(k); return true; }
  const n = (codeFails.get(k) || 0) + 1;
  if (n >= MAX_CODE_FAILS) {
    codeFails.delete(k);
    db.prepare(`UPDATE users SET ${column} = NULL WHERE id = ? AND ${column} = ?`).run(user.id, code);
  } else {
    if (codeFails.size >= 10_000) codeFails.clear();
    codeFails.set(k, n);
  }
  return false;
}

// Registro: crea la cuenta SIN verificar y envía un código por email. No emite tokens todavía.
app.post("/auth/register", wrap(async (req, res) => {
  // wrappedPrivateKeyPw / pwSalt (apps antiguas) se ignoran a propósito: la clave privada envuelta con la
  // contraseña permitía que quien controle el servidor la abriera al ver la contraseña en el login.
  const { password, birthDate, publicKey, name } = req.body || {};
  const email = normEmail(req.body?.email);
  const displayName = cleanName(name);
  if (!email) return res.status(400).json({ error: "email_required" });
  if (!password || String(password).length < 8) return res.status(400).json({ error: "weak_password", hint: "mínimo 8 caracteres" });
  const age = ageFromDOB(birthDate);
  if (age === null) return res.status(400).json({ error: "birth_date_required", hint: "formato YYYY-MM-DD" });
  if (age < 18) return res.status(403).json({ error: "underage", hint: "el servicio es solo para mayores de 18" });

  const code = newVerifyCode(), expires = now() + VERIFY_TTL_MS;
  let owner = null;
  const existing = userByEmail(req.body?.email);
  // Siempre el mismo trabajo (un hash y una comprobación), esté como esté el correo.
  const newHash = hashPassword(password);
  const samePassword = verifyPassword(password, existing?.password_hash || DUMMY_HASH);
  if (existing) {
    // Ya hay cuenta: no cambia nada y se avisa al dueño por correo.
    if (existing.email_verified) {
      db.prepare("UPDATE users SET attempt_hash=? WHERE id=?").run(newHash, existing.id);
      mailLater(existing, sendAccountExists(existing.email, pickLang(req)));
      return res.json({ needsVerification: true, email });
    }
    // Cuenta sin verificar: solo puede cambiar sus datos quien conoce la contraseña del registro
    // pendiente (el mismo usuario que reinstala o reintenta). Con otra contraseña no se sabe quién es el
    // dueño del correo: se anula el registro pendiente (credenciales y código) y nadie puede registrar
    // ese correo durante VERIFY_TTL_MS. La respuesta es la de siempre; lo que ha pasado se cuenta por correo.
    const waiting = !existing.password_hash && existing.verify_expires > now();
    if (waiting || (existing.password_hash && !samePassword)) {
      if (waiting) db.prepare("UPDATE users SET attempt_hash=? WHERE id=?").run(newHash, existing.id);
      else {
        db.prepare(`UPDATE users SET password_hash=NULL, public_key=NULL, wrapped_private_key_pw=NULL, pw_salt=NULL,
                    verify_code=NULL, verify_expires=?, display_name=NULL, attempt_hash=? WHERE id=?`)
          .run(now() + VERIFY_TTL_MS, newHash, existing.id);
        console.warn(`⚠ Registro en conflicto para un correo sin verificar: registro pendiente anulado (id ${existing.id})`);
      }
      mailLater(existing, sendSignupCancelled(existing.email, pickLang(req)));
      return res.json({ needsVerification: true, email });
    }
    db.prepare(`UPDATE users SET password_hash=?, public_key=?, wrapped_private_key_pw=?, pw_salt=?,
                verify_code=?, verify_expires=?, display_name=?, attempt_hash=NULL WHERE id=?`)
      .run(newHash, publicKey || null, null, null, code, expires, displayName, existing.id);
    owner = existing;
  } else {
    const id = randomId();
    db.prepare(`INSERT INTO users (id,email,password_hash,public_key,age_verified,age_method,
                wrapped_private_key_pw,pw_salt,email_verified,verify_code,verify_expires,created_at,display_name)
                VALUES (?,?,?,?,1,'self_dob',?,?,0,?,?,?,?)`)
      .run(id, email, newHash, publicKey || null, null, null, code, expires, now(), displayName);
    owner = { id, email };
  }
  mailLater(owner, sendCode("verify", owner.email, code, pickLang(req)));
  // El código nunca vuelve en la respuesta HTTP, ni siquiera si el correo falla: pedirlo no
  // debe bastar para tomar una cuenta ajena (issue #5). Sin SMTP, mailer.js lo imprime en consola.
  res.json({ needsVerification: true, email });
}));

// Verificar el email con el código → marca verificado y emite tokens.
app.post("/auth/verify", (req, res) => {
  const { email, code } = req.body || {};
  const user = userByEmail(email);
  // La misma respuesta sin cuenta, con la cuenta ya verificada o con un registro anulado por conflicto
  // (sin contraseña no se verifica nada).
  if (!user || user.email_verified || !user.password_hash || !codeMatches(user, "verify_code", code))
    return res.status(400).json({ error: "invalid_code" });
  if (!user.verify_expires || user.verify_expires < now())
    return res.status(400).json({ error: "expired_code", hint: "pide un código nuevo" });
  db.prepare("UPDATE users SET email_verified=1, verify_code=NULL, verify_expires=NULL WHERE id=?").run(user.id);
  res.json({ userId: user.id, ...issueTokens(user.id) });
});

// Reenviar el código de verificación.
app.post("/auth/resend", wrap(async (req, res) => {
  const user = userByEmail(req.body?.email);
  if (!user) return res.json({ ok: true }); // no revelar si existe
  // Sin código que mandar (ya hay cuenta, o el registro se anuló): se repite el aviso que lo explica.
  if (user.email_verified || !user.password_hash) {
    mailLater(user, (user.email_verified ? sendAccountExists : sendSignupCancelled)(user.email, pickLang(req)));
    return res.json({ ok: true });
  }
  const code = newVerifyCode();
  db.prepare("UPDATE users SET verify_code=?, verify_expires=? WHERE id=?").run(code, now() + VERIFY_TTL_MS, user.id);
  mailLater(user, sendCode("verify", user.email, code, pickLang(req)));
  res.json({ ok: true });
}));

// SSO con Google / Apple. El cliente obtiene el ID token del proveedor (permisos mínimos: email)
// y lo manda acá. El servidor lo valida, y crea o loguea al usuario por su email (ya verificado
// por el proveedor). Para usuarios nuevos se exige fecha de nacimiento (18+), ya que el scope
// mínimo de Google/Apple no la incluye.
app.post("/auth/sso", wrap(async (req, res) => {
  const { provider, idToken, birthDate, publicKey } = req.body || {};
  const aud = audienceFor(provider);
  if (!aud) return res.status(400).json({ error: "sso_not_configured", hint: `falta ${provider === "apple" ? "APPLE_CLIENT_ID" : "GOOGLE_CLIENT_ID"}` });
  let info;
  try { info = await verifyIdToken(provider, idToken, aud); }
  catch (e) { return res.status(401).json({ error: "invalid_sso_token", detail: e.message }); }
  if (!info.email) return res.status(400).json({ error: "no_email", hint: "el proveedor no entregó un email" });
  // Sin email verificado por el proveedor no se crea ni se abre ninguna cuenta con ese email.
  if (!info.emailVerified) return res.status(403).json({ error: "email_not_verified", hint: "el proveedor no verificó el email" });

  let user = userByEmail(info.email);
  if (!user) {
    const age = ageFromDOB(birthDate);
    if (age === null) return res.status(400).json({ error: "birth_date_required", hint: "edad 18+ obligatoria" });
    if (age < 18) return res.status(403).json({ error: "underage" });
    const id = randomId();
    // SSO: sin contraseña. Email ya verificado por el proveedor. Edad confirmada por DOB.
    db.prepare(`INSERT INTO users (id,email,public_key,email_verified,age_verified,age_method,created_at)
                VALUES (?,?,?,1,1,?, ?)`).run(id, normEmail(info.email), publicKey || null, "self_dob+" + provider, now());
    user = db.prepare("SELECT * FROM users WHERE id = ?").get(id);
  } else if (!user.email_verified) {
    // Fila sin verificar de un registro con contraseña. El proveedor acaba de probar que este cliente
    // controla el correo: la cuenta pasa a ser suya y se descarta lo que puso el registro pendiente
    // (contraseña, clave pública, nombre), que pudo crear cualquiera.
    db.prepare(`UPDATE users SET email_verified=1, password_hash=NULL, public_key=?, wrapped_private_key=NULL,
                wrapped_private_key_pw=NULL, pw_salt=NULL, verify_code=NULL, verify_expires=NULL, display_name=NULL
                WHERE id=?`).run(publicKey || null, user.id);
    closeSessions(user.id);
    user = db.prepare("SELECT * FROM users WHERE id = ?").get(user.id);
  } else if (publicKey && !user.public_key) {
    db.prepare("UPDATE users SET public_key = ? WHERE id = ?").run(publicKey, user.id);
  }
  if (user.suspended_at) return res.status(403).json({ error: "account_suspended" });
  res.json({ userId: user.id, publicKey: user.public_key, ...issueTokens(user.id) });
}));

// Login con email + contraseña (requiere email verificado). Devuelve solo tokens: la contraseña sirve para
// autenticar, nunca para abrir claves. En un dispositivo nuevo la clave se recupera con la frase.
app.post("/auth/login", (req, res) => {
  const { email, password } = req.body || {};
  const user = userByEmail(email);
  const good = verifyPassword(password || "", user?.password_hash || DUMMY_HASH) && !!user?.password_hash;
  // attempt_hash: contraseña de un registro que no llegó a crear nada. Nunca da acceso; solo recibe la misma
  // respuesta que cualquier registro sin verificar.
  const attempted = verifyPassword(password || "", user?.attempt_hash || DUMMY_HASH) && !!user?.attempt_hash;
  if (!good && !attempted) return res.status(401).json({ error: "invalid_credentials" });
  if (!good || !user.email_verified) return res.status(403).json({ error: "email_not_verified", hint: "verifica tu correo primero" });
  if (user.suspended_at) return res.status(403).json({ error: "account_suspended" });
  res.json({
    userId: user.id,
    publicKey: user.public_key,
    ...issueTokens(user.id),
  });
});

// --- Password Recovery ---
// Paso 1: Pedir código para resetear contraseña
app.post("/auth/password/reset-request", wrap(async (req, res) => {
  const user = userByEmail(req.body?.email);
  if (!user) return res.json({ ok: true }); // No revelar si el usuario existe o no

  const code = newVerifyCode();
  const expires = now() + VERIFY_TTL_MS;
  db.prepare("UPDATE users SET verify_code=?, verify_expires=? WHERE id=?").run(code, expires, user.id);

  mailLater(user, sendCode("reset", user.email, code, pickLang(req)));
  // Si el email no salió, el código no se devuelve (issue #5).
  res.json({ ok: true });
}));

// Paso 2: Confirmar código y cambiar contraseña
app.post("/auth/password/reset-confirm", (req, res) => {
  const { email, code, newPassword } = req.body || {};
  if (!newPassword || String(newPassword).length < 8)
    return res.status(400).json({ error: "weak_password", hint: "mínimo 8 caracteres" });

  const user = userByEmail(email);
  if (!codeMatches(user, "verify_code", code))
    return res.status(400).json({ error: "invalid_code" });
  if (!user.verify_expires || user.verify_expires < now())
    return res.status(400).json({ error: "expired_code" });

  db.prepare("UPDATE users SET password_hash=?, verify_code=NULL, verify_expires=NULL WHERE id=?")
    .run(hashPassword(newPassword), user.id);
  // Cierra las sesiones abiertas: quien tuviera una no puede renovarla (el token de acceso dura 15 min).
  closeSessions(user.id);

  res.json({ ok: true });
});

// =====================================================================
// RECUPERACION E2EE (clave privada envuelta con la frase de recuperacion)
// =====================================================================
// El cliente envuelve su clave privada X25519 con una clave derivada de la frase y la sube.
// El servidor solo la almacena; sin la frase no puede abrirla.
app.post("/auth/recovery", auth, (req, res) => {
  const { wrappedPrivateKey } = req.body || {};
  if (!wrappedPrivateKey) return res.status(400).json({ error: "wrapped_private_key_required" });
  db.prepare("UPDATE users SET wrapped_private_key = ? WHERE id = ?").run(wrappedPrivateKey, req.user.id);
  res.json({ ok: true });
});

// En un dispositivo nuevo: tras loguearse, el cliente baja su clave privada envuelta,
// la abre con la frase y restaura el acceso a las DEK existentes.
app.get("/auth/recovery", auth, (req, res) => {
  const row = db.prepare("SELECT wrapped_private_key, public_key FROM users WHERE id = ?").get(req.user.id);
  res.json({ wrappedPrivateKey: row?.wrapped_private_key ?? null, publicKey: row?.public_key ?? null });
});

// Subir/actualizar la clave publica del usuario (E2EE).
app.post("/auth/public-key", auth, (req, res) => {
  const { publicKey } = req.body || {};
  if (!publicKey) return res.status(400).json({ error: "public_key_required" });
  // Solo la primera vez. La clave de una cuenta no se cambia con la sesión: las claves de sus grupos están
  // selladas para ella y el grupo le dio acceso con ella. Quien la perdió usa el código de recuperación.
  if (req.user.public_key && req.user.public_key !== publicKey) return res.status(409).json({ error: "public_key_exists" });
  db.prepare("UPDATE users SET public_key = ? WHERE id = ? AND public_key IS NULL").run(publicKey, req.user.id);
  res.json({ ok: true });
});

app.post("/auth/refresh", (req, res) => {
  const { refreshToken } = req.body || {};
  if (!refreshToken) return res.status(400).json({ error: "refresh_required" });
  const row = db.prepare("SELECT * FROM refresh_tokens WHERE token_hash = ?").get(hashRefresh(refreshToken));
  if (!row) return res.status(401).json({ error: "invalid_refresh" });
  if (row.expires_at < Math.floor(Date.now() / 1000)) {
    db.prepare("DELETE FROM refresh_tokens WHERE token_hash = ?").run(row.token_hash);
    return res.status(401).json({ error: "expired_refresh" });
  }
  db.prepare("DELETE FROM refresh_tokens WHERE token_hash = ?").run(row.token_hash);
  res.json({ userId: row.user_id, ...issueTokens(row.user_id) });
});

app.post("/auth/logout", (req, res) => {
  const { refreshToken, newsToken, restoreId } = req.body || {};
  if (newsToken) dropNewsToken(newsToken);
  if (restoreId) dropRestoreKey(restoreId);
  if (refreshToken) db.prepare("DELETE FROM refresh_tokens WHERE token_hash = ?").run(hashRefresh(refreshToken));
  res.json({ ok: true });
});

// =====================================================================
// RECUPERAR LA SESIÓN AL CAMBIAR DE MÓVIL (src/restore.js)
// =====================================================================
const RESTORE_TTL_MS = 365 * 24 * 60 * 60 * 1000;   // la app crea otra cada mes mientras se use
const MAX_RESTORE_KEYS = 10;                        // por cuenta
// Como la llave de avisos: basta con conocer su id, que es largo y aleatorio, para darla de baja.
const dropRestoreKey = (id) => db.prepare("DELETE FROM restore_keys WHERE id = ?").run(id);

app.post("/me/restore/options", auth, (req, res) => res.json(restore.createOptions(req.user.id)));

// Alta. Pide también el refresh token: con un token de acceso robado (dura 15 min) no se puede dejar una puerta abierta.
app.post("/me/restore", auth, limit({ name: "restore-new", windowMs: HOUR, max: 20, key: byUser }), (req, res) => {
  const { credential, refreshToken, restoreId } = req.body || {};
  const session = refreshToken && db.prepare("SELECT 1 FROM refresh_tokens WHERE token_hash = ? AND user_id = ? AND expires_at > ?")
    .get(hashRefresh(refreshToken), req.user.id, Math.floor(now() / 1000));
  if (!session) return res.status(403).json({ error: "session_required" });
  let key;
  try { key = restore.verifyCreate(credential, req.user.id); }
  catch { return res.status(400).json({ error: "invalid_restore_key" }); }
  if (db.prepare("SELECT 1 FROM restore_keys WHERE id = ?").get(key.id)) return res.status(400).json({ error: "invalid_restore_key" });
  if (restoreId) db.prepare("DELETE FROM restore_keys WHERE id = ? AND user_id = ?").run(restoreId, req.user.id);
  db.prepare("INSERT INTO restore_keys (id,user_id,public_key,origin,created_at) VALUES (?,?,?,?,?)")
    .run(key.id, req.user.id, key.publicKey, key.origin, now());
  db.prepare(`DELETE FROM restore_keys WHERE user_id = ? AND rowid NOT IN
              (SELECT rowid FROM restore_keys WHERE user_id = ? ORDER BY created_at DESC, rowid DESC LIMIT ?)`)
    .run(req.user.id, req.user.id, MAX_RESTORE_KEYS);
  res.json({ restoreId: key.id });
});

app.post("/auth/restore/options", (_req, res) => res.json(restore.getOptions()));
app.post("/auth/restore", (req, res) => {
  try {
    const { credential } = req.body || {};
    const key = db.prepare(`SELECT r.*, u.terms_version FROM restore_keys r JOIN users u ON u.id = r.user_id
      WHERE r.id = ? AND r.created_at > ? AND u.suspended_at IS NULL`).get(restore.credentialId(credential), now() - RESTORE_TTL_MS);
    if (!key) throw new Error("no existe");
    restore.verifyGet(credential, key);
    res.json({ userId: key.user_id, restoreId: key.id, termsVersion: key.terms_version ?? null, ...issueTokens(key.user_id) });
  } catch { res.status(401).json({ error: "invalid_restore_key" }); }
});

// Borrar la PROPIA cuenta y todo su rastro. Requiere estar autenticado.
// Sale de todos sus grupos; si un grupo queda vacío, se borra entero (items + blobs = crypto-shred).
function deleteUser(uid) {
  const myVaults = db.prepare("SELECT vault_id FROM vault_members WHERE user_id = ?").all(uid).map(r => r.vault_id);
  // Como salir de cada grupo, borrando sus fotos: los que quedan rotan la clave del grupo.
  for (const vid of myVaults) dropMember(vid, uid, uid, "left", true);
  db.prepare("DELETE FROM item_confirmations WHERE user_id = ?").run(uid);
  db.prepare("DELETE FROM screenshot_alerts WHERE user_id = ?").run(uid);
  closeSessions(uid);
  db.prepare("DELETE FROM invites WHERE inviter = ?").run(uid);
  db.prepare("DELETE FROM blocks WHERE user_id = ? OR blocked_id = ?").run(uid, uid);
  db.prepare("UPDATE reports SET reporter = NULL WHERE reporter = ?").run(uid);   // la denuncia sigue, sin quién la hizo
  db.prepare("UPDATE vault_events SET target_name = NULL WHERE target = ?").run(uid);   // los avisos quedan sin su nombre
  db.prepare("DELETE FROM users WHERE id = ?").run(uid);
}
app.post("/auth/delete-account", auth, (req, res) => {
  deleteUser(req.user.id);
  res.json({ ok: true });
});

// Lo mismo desde la web (/borrar-cuenta), para quien ya no tiene la app: un código al correo de la cuenta y
// confirmar. Quien lee ese buzón ya podía cambiar la contraseña y borrar la cuenta desde la app. El código va
// aparte del de verificar y del de la contraseña: uno pedido para otra cosa no sirve para borrar.
app.post("/auth/delete-request", (req, res) => {
  const user = userByEmail(req.body?.email);
  if (user) {
    const code = newVerifyCode();
    db.prepare("UPDATE users SET delete_code=?, delete_expires=? WHERE id=?").run(code, now() + VERIFY_TTL_MS, user.id);
    mailLater(user, sendCode("delete", user.email, code, pickLang(req)));
  }
  res.json({ ok: true }); // no revelar si existe
});
app.post("/auth/delete-confirm", (req, res) => {
  const { email, code } = req.body || {};
  const user = userByEmail(email);
  if (!codeMatches(user, "delete_code", code) || !(user.delete_expires > now()))
    return res.status(400).json({ error: "invalid_code" });
  deleteUser(user.id);
  res.json({ ok: true });
});

// =====================================================================
// GRUPOS (vaults): crear, listar, invitar, unirse. Hasta MAX_MEMBERS por grupo y MAX_VAULTS por usuario.
// =====================================================================
// Crear un grupo nuevo. El cliente genera la DEK localmente y la sube envuelta (POST /vault/keys).
app.post("/vaults", auth, (req, res) => {
  if (vaultCountOf(req.user.id) >= MAX_VAULTS)
    return res.status(409).json({ error: "max_vaults", hint: `máximo ${MAX_VAULTS} grupos` });
  const name = (req.body?.name || "Grupo").toString().slice(0, 60);
  const vaultId = randomId();
  db.prepare("INSERT INTO vaults (id,name,status,created_by,created_at) VALUES (?,?, 'active', ?, ?)").run(vaultId, name, req.user.id, now());
  db.prepare("INSERT INTO vault_members (vault_id,user_id) VALUES (?,?)").run(vaultId, req.user.id);
  const code = randomId(4).toUpperCase();
  db.prepare("INSERT INTO invites (code,vault_id,inviter,used,created_at) VALUES (?,?,?,0,?)")
    .run(code, vaultId, req.user.id, now());
  res.json({ vaultId, name, inviteCode: code });
});

// Lista de grupos del usuario.
app.get("/vaults", auth, (req, res) => {
  const vaults = vaultsOf(req.user.id).map(v => ({
    id: v.id, name: v.name, status: v.status,
    memberCount: membersOf(v.id).length, maxMembers: MAX_MEMBERS,
    latestAt: latestNews(v.id, req.user.id),
  }));
  res.json({ vaults, maxVaults: MAX_VAULTS });
});

// ---------- avisos sin contenido ----------
// El móvil pregunta cada cierto tiempo si hay algo nuevo; nadie más interviene (ni Google ni Apple). Pregunta con una
// llave aparte, que solo sirve para eso: no abre la sesión ni enseña grupos, nombres o fotos.
const NEWS_TTL_MS = REFRESH_TTL * 1000;   // la app pide otra llave al abrirse; sin abrirla, los avisos se acaban
const MAX_NEWS_TOKENS = 10;               // por cuenta: uno por móvil y de sobra

// Cuándo pasó lo último que hizo otra persona del grupo: subir una foto (que siga ahí) o entrar. 0 = nada.
function latestNews(vaultId, userId) {
  const photo = db.prepare("SELECT MAX(created_at) m FROM items WHERE vault_id = ? AND uploader <> ? AND delete_at IS NULL").get(vaultId, userId).m;
  const join = db.prepare("SELECT MAX(created_at) m FROM vault_events WHERE vault_id = ? AND kind = 'joined' AND target <> ?").get(vaultId, userId).m;
  return Math.max(photo ?? 0, join ?? 0);
}
const dropNewsToken = (t) => db.prepare("DELETE FROM news_tokens WHERE token_hash = ?").run(hashRefresh(String(t)));

// Activar los avisos en este móvil, o cambiar la llave que ya tenía ({ old }).
app.post("/me/news-token", auth, limit({ name: "news-token", windowMs: HOUR, max: 20, key: byUser }), (req, res) => {
  if (req.body?.old) dropNewsToken(req.body.old);
  const token = newRefreshToken();
  db.prepare("INSERT INTO news_tokens (token_hash,user_id,created_at) VALUES (?,?,?)").run(hashRefresh(token), req.user.id, now());
  db.prepare(`DELETE FROM news_tokens WHERE user_id = ? AND rowid NOT IN
              (SELECT rowid FROM news_tokens WHERE user_id = ? ORDER BY created_at DESC, rowid DESC LIMIT ?)`)
    .run(req.user.id, req.user.id, MAX_NEWS_TOKENS);
  res.json({ token });
});
// Desactivarlos. Basta con tener la llave, como al cerrar sesión.
app.post("/news/off", (req, res) => {
  if (req.body?.token) dropNewsToken(req.body.token);
  res.json({ ok: true });
});
app.get("/news", limit({ name: "news", windowMs: HOUR, max: 60, key: (req) => hashRefresh(String(req.headers.authorization || "")) }), (req, res) => {
  const h = String(req.headers.authorization || "");
  const row = h.startsWith("Bearer ") && db.prepare(`SELECT n.user_id FROM news_tokens n JOIN users u ON u.id = n.user_id
    WHERE n.token_hash = ? AND n.created_at > ? AND u.suspended_at IS NULL`).get(hashRefresh(h.slice(7)), now() - NEWS_TTL_MS);
  if (!row) return res.status(401).json({ error: "invalid_news_token" });
  res.json({ latest: Math.max(0, ...vaultsOf(row.user_id).map(v => latestNews(v.id, row.user_id))) });
});

// Codigo de invitacion de un grupo (para sumar gente, hasta MAX_MEMBERS). Reusable hasta llenarlo.
app.get("/vaults/:id/invite", auth, (req, res) => {
  const v = vaultsOf(req.user.id).find(x => x.id === req.params.id);
  if (!v) return res.status(404).json({ error: "no_vault" });
  if (membersOf(v.id).length >= MAX_MEMBERS) return res.status(409).json({ error: "vault_full" });
  let inv = db.prepare("SELECT * FROM invites WHERE vault_id = ? AND used = 0").get(v.id);
  if (inv && inviteExpired(inv)) { db.prepare("DELETE FROM invites WHERE code = ?").run(inv.code); inv = null; }
  if (!inv) {
    inv = { code: randomId(4).toUpperCase(), created_at: now() };
    db.prepare("INSERT INTO invites (code,vault_id,inviter,used,created_at) VALUES (?,?,?,0,?)")
      .run(inv.code, v.id, req.user.id, inv.created_at);
  }
  res.json({ vaultId: v.id, inviteCode: inv.code, hasInviteKey: !!inv.wrapped_key,
    expiresAt: inv.created_at + INVITE_TTL_MS });
});

// Un miembro sube la DEK envuelta con el secreto del codigo, para que quien se una la reciba sin que
// nadie mas tenga que abrir la app. El servidor solo guarda el blob; sin el secreto (que va dentro del
// codigo largo y nunca se envia aqui) no sirve. La primera subida gana: todas son equivalentes.
app.post("/vaults/:id/invite/key", auth, (req, res) => {
  const v = vaultsOf(req.user.id).find(x => x.id === req.params.id);
  if (!v) return res.status(404).json({ error: "no_vault" });
  const { code, wrappedKey } = req.body || {};
  if (typeof wrappedKey !== "string" || !wrappedKey) return res.status(400).json({ error: "missing_fields" });
  if (wrappedKey.length > 512) return res.status(400).json({ error: "too_large" });
  const inv = liveInvite(code);
  if (!inv || inv.vault_id !== v.id) return res.status(404).json({ error: "invalid_code" });
  // Con una clave vieja (app sin actualizar o grupo pendiente de rotar) el código daría a quien entra
  // una DEK que conoce quien se fue.
  if (v.rekey_needed) return res.status(409).json({ error: "rekey_required" });
  if (!keyVersionMatches(v, req.body.keyVersion)) return res.status(409).json({ error: "stale_key", keyVersion: v.key_version });
  db.prepare("UPDATE invites SET wrapped_key = ? WHERE code = ? AND wrapped_key IS NULL").run(wrappedKey, inv.code);
  // Con el blob llega el SHA-256 de la prueba de entrada, que sale del secreto del código. Desde entonces, para
  // unirse hay que traer esa prueba: saber solo los 8 caracteres que ve el servidor no basta.
  const { joinHash } = req.body;
  if (joinHash !== undefined) {
    if (!isHash(joinHash)) return res.status(400).json({ error: "bad_join_hash" });
    db.prepare("UPDATE invites SET join_hash = ? WHERE code = ? AND join_hash IS NULL").run(joinHash, inv.code);
  }
  res.json({ ok: true });
});

// Antes de unirse: el blob de la invitacion (o null si es un codigo viejo). Permite comprobar el secreto
// en el cliente y NO unir al grupo si el codigo largo esta mal escrito.
const pairPerUser = limit({ name: "pair-user", windowMs: 15 * MIN, max: Number(process.env.RL_PAIR_PER_15MIN || 30), key: byUser });
app.get("/pair/invite-key/:code", auth, pairPerUser, (req, res) => {
  const inv = liveInvite(req.params.code);
  if (!inv || blockedBetween(req.user.id, membersOf(inv.vault_id))) return res.status(404).json({ error: "invalid_code" });
  res.json({ inviteKey: inv.wrapped_key ?? null });
});

// 32 bytes en Base64.
const isHash = (v) => typeof v === "string" && /^[A-Za-z0-9+/]{43}=$/.test(v);
// La prueba de entrada es correcta si su SHA-256 es el que subió quien invita.
function proofMatches(inv, proof) {
  if (!isHash(proof)) return false;
  const calc = crypto.createHash("sha256").update(Buffer.from(proof, "base64")).digest();
  const want = Buffer.from(inv.join_hash, "base64");
  return want.length === calc.length && crypto.timingSafeEqual(want, calc);
}
// INVITE_PROOF_REQUIRED=1: tampoco valen los códigos sin prueba (los de apps anteriores a la 0.31.0).
const PROOF_REQUIRED = process.env.INVITE_PROOF_REQUIRED === "1";

// Unirse a un grupo por codigo (reusable hasta MAX_MEMBERS).
app.post("/pair/accept", auth, pairPerUser, (req, res) => {
  const { code, proof } = req.body || {};
  const inv = liveInvite(code);
  if (!inv) return res.status(404).json({ error: "invalid_code" });
  if (inv.join_hash ? !proofMatches(inv, proof) : PROOF_REQUIRED) return res.status(403).json({ error: "proof_required" });
  const members = membersOf(inv.vault_id);
  if (members.includes(req.user.id)) return res.status(409).json({ error: "already_member" });
  if (members.length >= MAX_MEMBERS) return res.status(409).json({ error: "vault_full" });
  // Con un bloqueo de por medio el código responde como si no existiera: no dice que hay un bloqueo ni de quién.
  if (blockedBetween(req.user.id, members)) return res.status(404).json({ error: "invalid_code" });
  if (vaultCountOf(req.user.id) >= MAX_VAULTS) return res.status(409).json({ error: "max_vaults" });
  db.prepare("INSERT INTO vault_members (vault_id,user_id) VALUES (?,?)").run(inv.vault_id, req.user.id);
  db.prepare("INSERT INTO vault_events (vault_id,kind,actor,target,target_name,created_at) VALUES (?,?,?,?,?,?)")
    .run(inv.vault_id, "joined", req.user.id, req.user.id, req.user.display_name ?? null, now());
  res.json({ vaultId: inv.vault_id });
});

// Anular el código de invitación antes de que caduque. Cualquier integrante puede (cualquiera puede verlo
// y compartirlo). Con él se va el blob con la clave; el próximo GET /vaults/:id/invite crea un código nuevo.
// Con ?rotate=1 (apps desde la 0.31.0), si el código llevaba la clave, el grupo queda pendiente de cambiarla. Las
// anteriores no lo piden: enseñan el código nuevo antes de rotar, y la rotación lo anularía.
app.delete("/vaults/:id/invite", auth, (req, res) => {
  const v = vaultsOf(req.user.id).find(x => x.id === req.params.id);
  if (!v) return res.status(404).json({ error: "no_vault" });
  const rekey = req.query.rotate === "1" && v.status === "active" &&
    !!db.prepare("SELECT 1 FROM invites WHERE vault_id = ? AND wrapped_key IS NOT NULL").get(v.id);
  db.exec("BEGIN");
  let r;
  try {
    r = db.prepare("DELETE FROM invites WHERE vault_id = ?").run(v.id);
    if (rekey) db.prepare("UPDATE vaults SET rekey_needed = 1 WHERE id = ?").run(v.id);
    db.exec("COMMIT");
  } catch (e) { db.exec("ROLLBACK"); throw e; }
  res.json({ ok: true, revoked: Number(r.changes), rekeyNeeded: rekey || !!v.rekey_needed });
});

// Sacar a otro integrante. Sus fotos se borran para todos. El grupo queda pendiente de rotar la clave (ver dropMember).
app.post("/vaults/:id/members/:userId/remove", auth, (req, res) => {
  const v = vaultsOf(req.user.id).find(x => x.id === req.params.id);
  if (!v || v.status !== "active") return res.status(404).json({ error: "no_vault" });
  const target = req.params.userId;
  if (target === req.user.id) return res.status(400).json({ error: "use_leave" });
  if (!membersOf(v.id).includes(target)) return res.status(404).json({ error: "not_a_member" });
  if (!canRemove(v, req.user.id, target)) return res.status(403).json({ error: "forbidden" });
  dropMember(v.id, target, req.user.id, "removed", true);
  res.json({ ok: true, rekeyNeeded: true, keyVersion: v.key_version });
});

// ---------- términos, denuncias y bloqueos ----------
// ¿Alguna de estas personas bloqueó a userId, o al revés?
function blockedBetween(userId, others) {
  const q = db.prepare("SELECT 1 FROM blocks WHERE (user_id = ? AND blocked_id = ?) OR (user_id = ? AND blocked_id = ?)");
  return others.some(o => q.get(userId, o, o, userId));
}

// La app pide aceptar los términos antes de enseñar los grupos. Aquí queda constancia de qué versión y cuándo.
app.post("/me/terms", auth, (req, res) => {
  const { version } = req.body || {};
  if (!/^\d{4}-\d{2}-\d{2}$/.test(version || "")) return res.status(400).json({ error: "invalid_field", field: "version" });
  db.prepare("UPDATE users SET terms_version = ?, terms_at = ? WHERE id = ?").run(version, now(), req.user.id);
  res.json({ ok: true });
});

// Denunciar una foto (itemId) o a un integrante (userId). El grupo no se entera. No viaja ninguna foto:
// el servidor no puede abrirlas y la app tampoco la manda.
const REPORT_REASONS = new Set(["minor", "consent", "harassment", "illegal", "other"]);
const MAX_DETAILS = 1000;
const REPORT_TTL_MS = 365 * 24 * HOUR;   // un año, como dice la política de privacidad
app.post("/vaults/:id/report", auth, limit({ name: "report", windowMs: HOUR, max: 10, key: byUser }), (req, res) => {
  const v = vaultsOf(req.user.id).find(x => x.id === req.params.id);
  if (!v) return res.status(404).json({ error: "no_vault" });
  const { itemId, userId, reason, details } = req.body || {};
  if (!REPORT_REASONS.has(reason)) return res.status(400).json({ error: "invalid_field", field: "reason" });
  let target = userId;
  if (itemId) {
    target = db.prepare("SELECT uploader FROM items WHERE id = ? AND vault_id = ?").get(itemId, v.id)?.uploader;
    if (!target) return res.status(404).json({ error: "no_item" });
  } else if (!membersOf(v.id).includes(target)) return res.status(404).json({ error: "not_a_member" });
  if (target === req.user.id) return res.status(400).json({ error: "own_content" });
  const r = { id: randomId(), reporter: req.user.id, target, vaultId: v.id, itemId: itemId || null, reason,
    details: String(details || "").trim().slice(0, MAX_DETAILS) || null };
  db.prepare("INSERT INTO reports (id,reporter,target,vault_id,item_id,reason,details,created_at) VALUES (?,?,?,?,?,?,?,?)")
    .run(r.id, r.reporter, r.target, r.vaultId, r.itemId, r.reason, r.details, now());
  sendReport(r).catch(e => console.error(`✗ Aviso de denuncia ${r.id} no enviado: ${e.message}`));
  res.json({ ok: true });
});

// Bloquear a un integrante: sale de todos los grupos que comparte con quien bloquea (como al sacarlo) y no
// pueden volver a coincidir en ninguno. Bloquear y sacar van juntos: si no, seguiría viendo las fotos.
app.post("/vaults/:id/members/:userId/block", auth, (req, res) => {
  const mine = vaultsOf(req.user.id), target = req.params.userId;
  const v = mine.find(x => x.id === req.params.id);
  if (!v) return res.status(404).json({ error: "no_vault" });
  if (target === req.user.id) return res.status(400).json({ error: "use_leave" });
  if (!membersOf(v.id).includes(target)) return res.status(404).json({ error: "not_a_member" });
  const name = db.prepare("SELECT display_name FROM users WHERE id = ?").get(target)?.display_name ?? null;
  db.prepare("INSERT OR IGNORE INTO blocks (user_id,blocked_id,blocked_name,created_at) VALUES (?,?,?,?)")
    .run(req.user.id, target, name, now());
  for (const g of mine) if (membersOf(g.id).includes(target)) dropMember(g.id, target, req.user.id, "removed", true);
  res.json({ ok: true });
});
app.get("/me/blocks", auth, (req, res) => {
  res.json({ blocks: db.prepare("SELECT blocked_id AS userId, blocked_name AS name FROM blocks WHERE user_id = ? ORDER BY created_at DESC")
    .all(req.user.id) });
});
app.delete("/me/blocks/:userId", auth, (req, res) => {
  db.prepare("DELETE FROM blocks WHERE user_id = ? AND blocked_id = ?").run(req.user.id, req.params.userId);
  res.json({ ok: true });
});

// Salir uno mismo del grupo. Si era el último, el grupo se borra entero (crypto-shred).
// deletePhotos: true borra las fotos que subió; false las deja. Sin el campo se dejan, que es lo que
// avisan las apps hasta la 0.21.0.
app.post("/vaults/:id/leave", auth, (req, res) => {
  const v = vaultsOf(req.user.id).find(x => x.id === req.params.id);
  if (!v) return res.status(404).json({ error: "no_vault" });
  const wipe = req.body?.deletePhotos;
  if (wipe !== undefined && typeof wipe !== "boolean") return res.status(400).json({ error: "invalid_field" });
  const deleted = dropMember(v.id, req.user.id, req.user.id, "left", wipe === true);
  res.json({ ok: true, vaultDeleted: deleted });
});

// =====================================================================
// DISTRIBUCION DE CLAVES (E2EE)
// =====================================================================
// Guarda la DEK envuelta (sealed-box) para un integrante. El servidor solo la almacena.
app.post("/vault/keys", auth, (req, res) => {
  const v = currentVault(req);
  if (!v || v.status === "destroyed") return res.status(404).json({ error: "no_vault" });
  const { forUserId, wrappedDek } = req.body || {};
  if (!forUserId || !wrappedDek) return res.status(400).json({ error: "missing_fields" });
  if (!membersOf(v.id).includes(forUserId)) return res.status(400).json({ error: "not_a_member" });
  if (!keyVersionMatches(v, req.body.keyVersion)) return res.status(409).json({ error: "stale_key", keyVersion: v.key_version });
  // La clave de otro integrante solo se crea, nunca se pisa: si no, cualquiera del grupo podría dejar a
  // otro sin acceso o colarle una clave conocida. La propia sí se puede reemplazar.
  if (forUserId !== req.user.id &&
      db.prepare("SELECT 1 FROM vault_keys WHERE vault_id = ? AND user_id = ?").get(v.id, forUserId))
    return res.status(409).json({ error: "key_exists" });
  db.prepare("INSERT OR REPLACE INTO vault_keys (vault_id,user_id,wrapped_dek) VALUES (?,?,?)")
    .run(v.id, forUserId, wrappedDek);
  res.json({ ok: true });
});

// Mi DEK envuelta (la que puedo abrir con mi clave privada). null si todavia no me la compartieron.
app.get("/vault/key", auth, (req, res) => {
  const v = currentVault(req);
  if (!v || v.status === "destroyed") return res.status(410).json({ error: "vault_destroyed" });
  const row = db.prepare("SELECT wrapped_dek FROM vault_keys WHERE vault_id = ? AND user_id = ?")
    .get(v.id, req.user.id);
  res.json({ wrappedDek: row?.wrapped_dek ?? null, keyVersion: v.key_version, rekeyNeeded: !!v.rekey_needed });
});

// Cadena de claves anteriores: cada entrada es la DEK(version-1) cifrada con la DEK(version). Con la DEK
// vigente el cliente baja hasta la versión de cualquier foto vieja. Sin la DEK vigente no sirve de nada.
app.get("/vault/key/chain", auth, (req, res) => {
  const v = currentVault(req);
  if (!v || v.status === "destroyed") return res.status(410).json({ error: "vault_destroyed" });
  const chain = db.prepare("SELECT version, wrapped_prev FROM vault_key_chain WHERE vault_id = ? ORDER BY version DESC")
    .all(v.id).map(r => ({ version: r.version, wrappedPrev: r.wrapped_prev }));
  res.json({ keyVersion: v.key_version, chain });
});

// Rotar la DEK después de que alguien saliera. Lo hace un integrante que tiene la clave: genera una DEK
// nueva, la sella para cada integrante que tenía la anterior (los mismos, ni uno más ni uno menos: quien
// espera la clave la sigue recibiendo a mano con «Dar acceso») y sube la anterior cifrada con la nueva.
// Atómico y solo desde la versión vigente: si dos móviles rotan a la vez, el segundo recibe 409 y relee.
app.post("/vault/rotate", auth, (req, res) => {
  const v = currentVault(req);
  if (!v || v.status !== "active") return res.status(404).json({ error: "no_vault" });
  if (!v.rekey_needed) return res.status(409).json({ error: "no_rekey_needed", keyVersion: v.key_version });
  const { fromVersion, keys, prevWrapped } = req.body || {};
  if (!Number.isInteger(fromVersion) || !Array.isArray(keys) || typeof prevWrapped !== "string" || !prevWrapped)
    return res.status(400).json({ error: "missing_fields" });
  if (prevWrapped.length > 512 || keys.length > MAX_MEMBERS ||
      keys.some(k => !k || typeof k.userId !== "string" || typeof k.wrappedDek !== "string" || !k.wrappedDek || k.wrappedDek.length > 512))
    return res.status(400).json({ error: "bad_keys" });
  if (fromVersion !== v.key_version) return res.status(409).json({ error: "stale_version", keyVersion: v.key_version });
  const holders = db.prepare("SELECT user_id FROM vault_keys WHERE vault_id = ?").all(v.id).map(r => r.user_id);
  if (!holders.includes(req.user.id)) return res.status(403).json({ error: "no_key" });
  const ids = keys.map(k => k.userId);
  if (new Set(ids).size !== ids.length || ids.length !== holders.length || holders.some(h => !ids.includes(h)))
    return res.status(409).json({ error: "members_changed" });
  const next = v.key_version + 1;
  db.exec("BEGIN");
  try {
    db.prepare("INSERT INTO vault_key_chain (vault_id,version,wrapped_prev,created_at) VALUES (?,?,?,?)").run(v.id, next, prevWrapped, now());
    db.prepare("DELETE FROM vault_keys WHERE vault_id = ?").run(v.id);
    const ins = db.prepare("INSERT INTO vault_keys (vault_id,user_id,wrapped_dek) VALUES (?,?,?)");
    for (const k of keys) ins.run(v.id, k.userId, k.wrappedDek);
    db.prepare("UPDATE vaults SET key_version = ?, rekey_needed = 0 WHERE id = ?").run(next, v.id);
    db.prepare("DELETE FROM invites WHERE vault_id = ?").run(v.id);   // su blob llevaba la DEK anterior
    db.exec("COMMIT");
  } catch (e) { db.exec("ROLLBACK"); throw e; }
  res.json({ ok: true, keyVersion: next });
});

// Integrantes de la boveda con su clave publica y si ya tienen DEK (para que el que invita
// sepa a quien le falta repartir la clave).
app.get("/vault/members", auth, (req, res) => {
  const v = currentVault(req);
  if (!v) return res.json({ members: [] });
  const members = membersOf(v.id).map(uid => {
    const u = db.prepare("SELECT public_key FROM users WHERE id = ?").get(uid);
    const hasKey = !!db.prepare("SELECT 1 FROM vault_keys WHERE vault_id = ? AND user_id = ?").get(v.id, uid);
    return { userId: uid, publicKey: u?.public_key ?? null, hasKey };
  });
  res.json({ members });
});

// =====================================================================
// BOVEDA
// =====================================================================
// Borra de verdad las fotos cuyo borrado diferido ya venció (ventana de gracia cumplida).
function sweepExpiredItems(vaultId) {
  for (const it of db.prepare("SELECT * FROM items WHERE vault_id = ? AND delete_at IS NOT NULL AND delete_at <= ?").all(vaultId, now())) {
    deleteBlobs(it);
    db.prepare("DELETE FROM item_confirmations WHERE item_id = ?").run(it.id);
    db.prepare("DELETE FROM items WHERE id = ?").run(it.id);
  }
}

// Lo mismo para todos los grupos a la vez. Lo ejecuta un temporizador (ver abajo) para que
// la foto desaparezca a su hora aunque nadie abra la app (antes solo se borraba al pedir /vault).
function sweepAllExpiredItems() {
  const due = db.prepare("SELECT * FROM items WHERE delete_at IS NOT NULL AND delete_at <= ?").all(now());
  for (const it of due) {
    deleteBlobs(it);
    db.prepare("DELETE FROM item_confirmations WHERE item_id = ?").run(it.id);
    db.prepare("DELETE FROM items WHERE id = ?").run(it.id);
  }
  return due.length;
}

// Grupos enteros cuyo borrado diferido ya venció: sin esto las claves y las fotos seguían en el servidor
// hasta que alguien del grupo volviera a abrir la app.
function sweepExpiredVaults() {
  const due = db.prepare("SELECT id, destroyed_by FROM vaults WHERE status = 'pending_destroy' AND destroy_at IS NOT NULL AND destroy_at <= ?").all(now());
  for (const v of due) executeDestroy(v.id, v.destroyed_by);
  return due.length;
}

// Nombre visible del usuario (lo ven los demás integrantes de sus grupos).
app.post("/me/name", auth, (req, res) => {
  const n = cleanName(req.body?.name);
  if (!n) return res.status(400).json({ error: "name_required" });
  db.prepare("UPDATE users SET display_name = ? WHERE id = ?").run(n, req.user.id);
  res.json({ name: n });
});

app.get("/vault", auth, (req, res) => {
  const v = currentVault(req);
  if (!v) return res.json({ vault: null });
  sweepExpiredItems(v.id);   // ejecuta borrados diferidos vencidos
  const items = db.prepare("SELECT * FROM items WHERE vault_id = ? ORDER BY created_at").all(v.id)
    .map(it => {
      const confs = db.prepare("SELECT user_id FROM item_confirmations WHERE item_id = ?")
        .all(it.id).map(r => r.user_id);
      const mine = confs.includes(req.user.id);
      return {
        id: it.id, status: statusFor(mine), uploader: it.uploader, mime: it.mime,
        confirmedByMe: mine,
        confirmations: confs.length,
        deleteAt: it.delete_at, deletedBy: it.deleted_by,   // borrado diferido en curso
        keyVersion: it.key_version,                          // con qué versión de la DEK se cifró
        createdAt: it.created_at, hasThumb: !!it.thumb_path,
      };
    });
  const hasMyKey = !!db.prepare("SELECT 1 FROM vault_keys WHERE vault_id = ? AND user_id = ?")
    .get(v.id, req.user.id);
  // Avisos de captura de los ultimos 2 minutos (para mostrar a todo el grupo).
  const alerts = db.prepare("SELECT user_id, created_at FROM screenshot_alerts WHERE vault_id = ? AND created_at > ? ORDER BY created_at DESC")
    .all(v.id, now() - 120000).map(a => ({ userId: a.user_id, at: a.created_at }));
  // Quién entró, salió o fue sacado, últimos 7 días (lo más reciente primero).
  const recent = (cond) => db.prepare(`SELECT kind, actor, target, target_name, created_at FROM vault_events
                                       WHERE vault_id = ? AND created_at > ? AND ${cond} ORDER BY created_at DESC LIMIT 10`)
    .all(v.id, now() - 7 * 24 * HOUR)
    .map(e => ({ kind: e.kind, by: e.actor, userId: e.target, name: e.target_name, at: e.created_at }));
  res.json({
    me: req.user.id,
    vault: { id: v.id, name: v.name, status: v.status, destroyAt: v.destroy_at, destroyedBy: v.destroyed_by,
             hasMyKey, memberCount: membersOf(v.id).length, maxMembers: MAX_MEMBERS,
             keyVersion: v.key_version, rekeyNeeded: !!v.rekey_needed },
    members: membersOf(v.id),
    memberNames: membersOf(v.id).map(uid => ({
      userId: uid,
      name: db.prepare("SELECT display_name FROM users WHERE id = ?").get(uid)?.display_name ?? null,
    })),
    myName: db.prepare("SELECT display_name FROM users WHERE id = ?").get(req.user.id)?.display_name ?? null,
    items, alerts,
    // Las entradas van aparte: las apps hasta la 0.22.0 pintan como «salió» cualquier evento que no conocen.
    events: recent("kind <> 'joined'"),
    joins: recent("kind = 'joined'"),
  });
});

// Reportar una captura de pantalla (la app la detecta). Avisa a TODO el grupo.
app.post("/vault/screenshot", auth, (req, res) => {
  const v = currentVault(req);
  if (!v) return res.status(404).json({ error: "no_vault" });
  db.prepare("INSERT INTO screenshot_alerts (vault_id,user_id,created_at) VALUES (?,?,?)")
    .run(v.id, req.user.id, now());
  res.json({ ok: true });
});

// =====================================================================
// SUBIR  (el cliente sube ciphertext; el servidor NO cifra ni descifra)
// =====================================================================
app.post("/vault/items", auth,
  limit({ name: "upload-user", windowMs: HOUR, max: Number(process.env.RL_UPLOADS_PER_HOUR || 60), key: byUser }),
  (req, res) => {
  const v = currentVault(req);
  if (!v || v.status === "destroyed") return res.status(404).json({ error: "no_vault" });
  // Tope de elementos por grupo: el disco no crece sin límite por culpa de una cuenta.
  if (db.prepare("SELECT COUNT(*) c FROM items WHERE vault_id = ?").get(v.id).c >= MAX_ITEMS_PER_VAULT)
    return res.status(409).json({ error: "vault_items_limit", hint: `máximo ${MAX_ITEMS_PER_VAULT} elementos por grupo` });
  if (!Buffer.isBuffer(req.body) || req.body.length === 0)
    return res.status(400).json({ error: "empty_body", hint: "enviar ciphertext con Content-Type: application/octet-stream" });
  // Alguien salió y la DEK aún no se rotó: una foto nueva quedaría cifrada con una clave que esa persona tiene.
  if (v.rekey_needed) return res.status(409).json({ error: "rekey_required", keyVersion: v.key_version });
  if (!keyVersionMatches(v, req.headers["x-key-version"]))
    return res.status(409).json({ error: "stale_key", keyVersion: v.key_version });
  const id = randomId();
  const blobPath = putBlob(id, req.body);            // se guarda tal cual (ya viene cifrado)
  const mime = req.headers["x-mime"] || "image/jpeg";
  db.prepare(`INSERT INTO items (id,vault_id,uploader,blob_path,mime,status,key_version,created_at)
              VALUES (?,?,?,?,?, 'pending', ?, ?)`).run(id, v.id, req.user.id, blobPath, mime, v.key_version, now());
  db.prepare("INSERT OR IGNORE INTO item_confirmations (item_id,user_id) VALUES (?,?)").run(id, req.user.id);
  res.json({ itemId: id, status: statusFor(true) });
});

// La miniatura de una foto recién subida, cifrada en el móvil con la misma clave. Va aparte para que una app sin
// miniaturas siga funcionando: si falta, se enseña la foto entera. Solo la manda quien subió la foto y una vez.
app.post("/vault/items/:id/thumb", auth,
  limit({ name: "thumb-user", windowMs: HOUR, max: Number(process.env.RL_UPLOADS_PER_HOUR || 60), key: byUser }),
  (req, res) => {
  const v = currentVault(req);
  if (!v || v.status === "destroyed") return res.status(404).json({ error: "no_vault" });
  const item = db.prepare("SELECT * FROM items WHERE id = ? AND vault_id = ?").get(req.params.id, v.id);
  if (!item) return res.status(404).json({ error: "item_not_found" });
  if (item.uploader !== req.user.id) return res.status(403).json({ error: "only_uploader" });
  if (item.thumb_path) return res.status(409).json({ error: "already_has_thumb" });
  if (!Buffer.isBuffer(req.body) || req.body.length === 0) return res.status(400).json({ error: "empty_body" });
  if (req.body.length > MAX_THUMB_BYTES) return res.status(413).json({ error: "payload_too_large" });
  // La de la foto, no la vigente: si la clave rotó entre las dos subidas, la miniatura sigue siendo de esa foto.
  if (Number(req.headers["x-key-version"]) !== item.key_version) return res.status(409).json({ error: "stale_key", keyVersion: item.key_version });
  db.prepare("UPDATE items SET thumb_path = ? WHERE id = ?").run(putBlob(item.id + "-thumb", req.body), item.id);
  res.json({ itemId: item.id });
});

// =====================================================================
// ACEPTAR una foto. Cada integrante la acepta para sí: hasta entonces no la recibe, y no espera a los demás.
// Quien la sube ya la ha aceptado. El `status` que ven las apps es el de quien pregunta, no el del grupo, así
// las versiones anteriores (que abren las fotos 'shared') funcionan igual. La columna items.status no se usa.
// =====================================================================
function statusFor(acceptedByMe) { return acceptedByMe ? "shared" : "pending"; }
app.post("/vault/items/:id/confirm", auth, (req, res) => {
  const v = currentVault(req);
  if (!v || v.status === "destroyed") return res.status(404).json({ error: "no_vault" });
  const item = db.prepare("SELECT * FROM items WHERE id = ? AND vault_id = ?").get(req.params.id, v.id);
  if (!item) return res.status(404).json({ error: "item_not_found" });
  db.prepare("INSERT OR IGNORE INTO item_confirmations (item_id,user_id) VALUES (?,?)").run(item.id, req.user.id);
  const confs = db.prepare("SELECT COUNT(*) c FROM item_confirmations WHERE item_id = ?").get(item.id).c;
  res.json({ itemId: item.id, status: statusFor(true), confirmations: confs, members: membersOf(v.id).length });
});

// =====================================================================
// VER  (devuelve el ciphertext; el cliente lo descifra con la DEK)
// =====================================================================
// Contesta con el archivo que elija `file`. La miniatura sigue la misma regla que la foto: antes hay que aceptarla.
function sendItem(file) {
  return (req, res) => {
    const v = currentVault(req);
    if (!v || v.status === "destroyed") return res.status(410).json({ error: "vault_destroyed" });
    const item = db.prepare("SELECT * FROM items WHERE id = ? AND vault_id = ?").get(req.params.id, v.id);
    if (!item) return res.status(404).json({ error: "item_not_found" });
    if (!db.prepare("SELECT 1 FROM item_confirmations WHERE item_id = ? AND user_id = ?").get(item.id, req.user.id))
      return res.status(403).json({ error: "not_accepted_yet" });
    if (!file(item)) return res.status(404).json({ error: "no_thumb" });
    res.setHeader("Content-Type", "application/octet-stream");
    res.setHeader("Cache-Control", "no-store");
    res.send(getBlob(file(item)));                   // ciphertext tal cual
  };
}
app.get("/vault/items/:id/content", auth, sendItem(it => it.blob_path));
app.get("/vault/items/:id/thumb", auth, sendItem(it => it.thumb_path));

// =====================================================================
// BORRADO SELECTIVO (una foto). Unilateral y con ventana de gracia de 60s por defecto.
// =====================================================================
app.delete("/vault/items/:id", auth, (req, res) => {
  const v = currentVault(req);
  if (!v || v.status === "destroyed") return res.status(404).json({ error: "no_vault" });
  const item = db.prepare("SELECT * FROM items WHERE id = ? AND vault_id = ?").get(req.params.id, v.id);
  if (!item) return res.status(404).json({ error: "item_not_found" });
  const graceSeconds = req.query.graceSeconds !== undefined ? Number(req.query.graceSeconds) : 60;
  if (graceSeconds > 0) {
    const d = mergeDeletion(item.delete_at, item.deleted_by, req.user.id, now() + graceSeconds * 1000);
    db.prepare("UPDATE items SET delete_at = ?, deleted_by = ? WHERE id = ?").run(d.at, d.by, item.id);
    return res.json({ status: "pending_delete", deleteAt: d.at });
  }
  deleteBlobs(item);
  db.prepare("DELETE FROM item_confirmations WHERE item_id = ?").run(item.id);
  db.prepare("DELETE FROM items WHERE id = ?").run(item.id);
  res.json({ status: "deleted" });
});

// Cancelar el borrado diferido de una foto (solo quien lo pidió, dentro de la ventana).
app.post("/vault/items/:id/delete/cancel", auth, (req, res) => {
  const v = currentVault(req);
  if (!v) return res.status(404).json({ error: "no_vault" });
  const item = db.prepare("SELECT * FROM items WHERE id = ? AND vault_id = ?").get(req.params.id, v.id);
  if (!item || item.delete_at == null) return res.status(409).json({ error: "nothing_to_cancel" });
  if (item.deleted_by !== req.user.id) return res.status(403).json({ error: "only_initiator_can_cancel" });
  db.prepare("UPDATE items SET delete_at = NULL, deleted_by = NULL WHERE id = ?").run(item.id);
  res.json({ status: "active" });
});

// Borrar TODAS las fotos del grupo (manteniendo el grupo). Unilateral, con ventana de gracia.
app.post("/vault/clear", auth, (req, res) => {
  const v = currentVault(req);
  if (!v || v.status === "destroyed") return res.status(404).json({ error: "no_vault" });
  const graceSeconds = Number(req.body?.graceSeconds ?? 60);
  if (graceSeconds > 0) {
    const at = now() + graceSeconds * 1000;
    const upd = db.prepare("UPDATE items SET delete_at = ?, deleted_by = ? WHERE id = ?");
    for (const it of db.prepare("SELECT id, delete_at, deleted_by FROM items WHERE vault_id = ?").all(v.id)) {
      const d = mergeDeletion(it.delete_at, it.deleted_by, req.user.id, at);
      upd.run(d.at, d.by, it.id);
    }
    return res.json({ status: "pending_clear", deleteAt: at });
  }
  for (const it of db.prepare("SELECT * FROM items WHERE vault_id = ?").all(v.id)) {
    deleteBlobs(it);
    db.prepare("DELETE FROM item_confirmations WHERE item_id = ?").run(it.id);
  }
  db.prepare("DELETE FROM items WHERE vault_id = ?").run(v.id);
  res.json({ status: "cleared" });
});

// Cancelar el borrado diferido de todas las fotos (solo quien lo pidió).
app.post("/vault/clear/cancel", auth, (req, res) => {
  const v = currentVault(req);
  if (!v) return res.status(404).json({ error: "no_vault" });
  db.prepare("UPDATE items SET delete_at = NULL, deleted_by = NULL WHERE vault_id = ? AND deleted_by = ?")
    .run(v.id, req.user.id);
  res.json({ status: "active" });
});

// =====================================================================
// BORRADO UNILATERAL (TODO)
// =====================================================================
app.post("/vault/destroy", auth, (req, res) => {
  const v = currentVault(req);
  if (!v || v.status === "destroyed") return res.status(404).json({ error: "no_vault" });
  const graceSeconds = Number(req.body?.graceSeconds ?? 0);
  if (graceSeconds > 0) {
    const d = mergeDeletion(v.status === "pending_destroy" ? v.destroy_at : null, v.destroyed_by,
                            req.user.id, now() + graceSeconds * 1000);
    db.prepare("UPDATE vaults SET status='pending_destroy', destroy_at=?, destroyed_by=? WHERE id=?")
      .run(d.at, d.by, v.id);
    return res.json({ status: "pending_destroy", destroyAt: d.at });
  }
  executeDestroy(v.id, req.user.id);
  res.json({ status: "destroyed" });
});

app.post("/vault/destroy/cancel", auth, (req, res) => {
  const v = currentVault(req);
  if (!v) return res.status(404).json({ error: "no_vault" });
  if (v.status !== "pending_destroy") return res.status(409).json({ error: "nothing_to_cancel" });
  // El borrado es unilateral: SOLO quien lo inició puede cancelarlo (durante la ventana de gracia).
  if (v.destroyed_by !== req.user.id) return res.status(403).json({ error: "only_initiator_can_cancel" });
  db.prepare("UPDATE vaults SET status='active', destroy_at=NULL, destroyed_by=NULL WHERE id=?").run(v.id);
  res.json({ status: "active" });
});

// backup: "ok" si la última copia completa tiene menos de 36 h, "old" si no, y sin campo si aún no hay marca
// (la pone deploy/backup.sh al terminar bien).
const BACKUP_MARK = path.join(path.dirname(process.env.DB_PATH || "."), "backup-ok");
app.get("/health", (_req, res) => {
  const at = fs.statSync(BACKUP_MARK, { throwIfNoEntry: false })?.mtimeMs;
  res.json({ ok: true, backup: at === undefined ? undefined : now() - at < 36 * HOUR ? "ok" : "old" });
});

// Última versión publicada del APK, para quien no instaló desde Google Play. Se la pregunta el servidor a GitHub y la
// guarda unas horas: así el móvil no habla con GitHub hasta que la persona decide descargarla.
const APK_LATEST_URL = process.env.APK_LATEST_URL || "https://api.github.com/repos/sebaandrada-cell/boveda/releases/latest";
const APK_LATEST_TTL_MS = Number(process.env.APK_LATEST_TTL_MS || 6 * HOUR);
const apk = { version: null, until: 0, asking: null };
async function askApk() {
  try {
    const r = await fetch(APK_LATEST_URL, { headers: { Accept: "application/vnd.github+json" }, signal: AbortSignal.timeout(5000) });
    const v = r.ok && /^v?(\d{1,4}\.\d{1,4}\.\d{1,4})$/.exec(String((await r.json())?.tag_name));
    if (!v) throw new Error("sin versión");
    apk.version = v[1]; apk.until = now() + APK_LATEST_TTL_MS;
  } catch { apk.until = now() + Math.min(30 * MIN, APK_LATEST_TTL_MS); }   // se queda la última conocida
}
app.get("/app/latest", async (_req, res) => {
  if (now() >= apk.until) await (apk.asking ??= askApk().finally(() => { apk.asking = null; }));
  res.json({ version: apk.version });
});

// --- Admin: borrar TODOS los usuarios y sus datos (reset de pruebas). ---
// Protegido por ADMIN_TOKEN (definilo en el .env). Llamada:
//   curl -X POST https://parejas.duckdns.org/admin/wipe-users -H "X-Admin-Token: TU_TOKEN"
// En producción no existe (responde 404): con datos reales no hay reset que valga.
app.post("/admin/wipe-users", (req, res) => {
  if (process.env.NODE_ENV === "production") return res.status(404).json({ error: "not_found" });
  const token = req.headers["x-admin-token"] || (req.body && req.body.token);
  if (!process.env.ADMIN_TOKEN || !sameSecret(token || "", process.env.ADMIN_TOKEN))
    return res.status(403).json({ error: "forbidden", hint: "definí ADMIN_TOKEN en el .env y mandá el header X-Admin-Token" });
  let deletedUsers = 0;
  try { deletedUsers = db.prepare("SELECT COUNT(*) AS c FROM users").get().c; } catch (e) {}
  // Borrar también los blobs cifrados del disco, no solo las filas.
  for (const it of db.prepare("SELECT blob_path, thumb_path FROM items").all()) deleteBlobs(it);
  // Orden por dependencias (hijos antes que padres). Borra TODO: cuentas, grupos, items, claves.
  db.exec(`
    DELETE FROM item_confirmations;
    DELETE FROM items;
    DELETE FROM vault_keys;
    DELETE FROM vault_key_chain;
    DELETE FROM vault_events;
    DELETE FROM vault_members;
    DELETE FROM vaults;
    DELETE FROM screenshot_alerts;
    DELETE FROM refresh_tokens;
    DELETE FROM news_tokens;
    DELETE FROM restore_keys;
    DELETE FROM invites;
    DELETE FROM reports;
    DELETE FROM blocks;
    DELETE FROM users;
  `);
  res.json({ ok: true, deletedUsers });
});

// Manejador de errores global (va después de todas las rutas). Un fallo inesperado responde 500 en JSON,
// sin detalles internos, en lugar de la página de error de Express o de tirar el proceso.
app.use((err, req, res, _next) => {
  const status = Number.isInteger(err?.status) && err.status >= 400 && err.status < 500 ? err.status : 500;
  if (status === 500) console.error(`✗ ${req.method} ${req.path}: ${err?.stack || err}`);
  if (res.headersSent) return;
  res.status(status).json({ error: status === 500 ? "internal_error" : (err?.type || "bad_request") });
});
// Red de seguridad: una promesa rechazada que se escape queda en el log y no tumba el servidor.
process.on("unhandledRejection", (e) => console.error("✗ Promesa rechazada sin capturar:", e?.stack || e));

const PORT = process.env.PORT || 3000;
// Escuchar en TODAS las interfaces (0.0.0.0) para que sea accesible desde la red / internet
// (port forwarding en el router). HOST configurable por si se quiere limitar.
const HOST = process.env.HOST || "0.0.0.0";

// HTTPS directo (opcional): si se definen SSL_KEY_FILE y SSL_CERT_FILE, el servidor sirve TLS.
// Si no, sirve HTTP (para desarrollo local, o detrás de un proxy como Caddy que pone el HTTPS).
const SSL_KEY = process.env.SSL_KEY_FILE, SSL_CERT = process.env.SSL_CERT_FILE;

// Fail-fast: en producción NO arrancar con secretos por defecto (JWT firmable por cualquiera,
// KEK conocida). Evita desplegar sin configurar los secretos críticos.
if (process.env.NODE_ENV === "production") {
  const problems = [];
  if (!process.env.JWT_SECRET || process.env.JWT_SECRET.length < 16)
    problems.push("JWT_SECRET ausente o demasiado corto (≥16 chars): cualquiera podría falsificar tokens.");
  if ((process.env.KMS_PROVIDER || "local") === "local" && !(process.env.MASTER_KEY && process.env.MASTER_KEY.length === 64))
    problems.push("MASTER_KEY ausente o inválida (64 hex) con KMS local: la KEK quedaría en un valor conocido.");
  if (!smtpConfigured())
    problems.push("SMTP_HOST ausente: los códigos de verificación y de recuperación no llegarían a nadie.");
  if (problems.length) {
    console.error("Configuración insegura en producción:\n - " + problems.join("\n - "));
    process.exit(1);
  }
}

// Barredor de borrados diferidos vencidos. Cada SWEEP_INTERVAL_SEC (60 s por defecto).
if (process.env.NODE_ENV !== "test") {
  const every = Math.max(10, Number(process.env.SWEEP_INTERVAL_SEC || 60)) * 1000;
  setInterval(() => {
    try { const n = sweepAllExpiredItems(); if (n) console.log(`barredor: ${n} foto(s) borradas al vencer su plazo`); }
    catch (e) { console.error("barredor: fallo", e.message); }
    try { const n = sweepExpiredVaults(); if (n) console.log(`barredor: ${n} grupo(s) borrados al vencer su plazo`); }
    catch (e) { console.error("barredor: fallo en grupos", e.message); }
    try { db.prepare("DELETE FROM reports WHERE created_at < ?").run(now() - REPORT_TTL_MS); }
    catch (e) { console.error("barredor: fallo en denuncias", e.message); }
    try { db.prepare("DELETE FROM restore_keys WHERE created_at < ?").run(now() - RESTORE_TTL_MS); }
    catch (e) { console.error("barredor: fallo en llaves de sesión", e.message); }
    try { db.prepare("DELETE FROM news_tokens WHERE created_at < ?").run(now() - NEWS_TTL_MS); }
    catch (e) { console.error("barredor: fallo en avisos", e.message); }
  }, every).unref();
}

if (process.env.NODE_ENV !== "test") {
  const ips = Object.values(os.networkInterfaces()).flat()
    .filter(i => i && i.family === "IPv4" && !i.internal).map(i => i.address);
  const banner = (scheme) => {
    console.log(`Bóveda backend escuchando en ${HOST}:${PORT} (${scheme.toUpperCase()})`);
    console.log(`  Local:   ${scheme}://localhost:${PORT}`);
    for (const ip of ips) console.log(`  Red LAN: ${scheme}://${ip}:${PORT}   (IP privada para el port forwarding)`);
  };
  if (SSL_KEY && SSL_CERT) {
    const opts = { key: fs.readFileSync(SSL_KEY), cert: fs.readFileSync(SSL_CERT) };
    https.createServer(opts, app).listen(PORT, HOST, () => banner("https"));
  } else {
    http.createServer(app).listen(PORT, HOST, () => {
      banner("http");
      console.log(`  ⚠️  HTTP en claro. Para internet usá HTTPS (ver docs/HTTPS.md): proxy Caddy, túnel Cloudflare o SSL_CERT_FILE/SSL_KEY_FILE.`);
    });
  }
}

export { app, executeDestroy, sweepAllExpiredItems, sweepExpiredVaults };
