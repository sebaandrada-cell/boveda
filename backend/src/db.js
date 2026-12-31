// db.js — Persistencia con node:sqlite (incluido en Node >= 22.5, flag --experimental-sqlite).
// Guarda SOLO metadatos (cuentas, bovedas, items, claves envueltas). Las fotos van al object store.

import { DatabaseSync } from "node:sqlite";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const DB_PATH = process.env.DB_PATH || path.join(__dirname, "..", "data", "app.db");

import fs from "node:fs";
fs.mkdirSync(path.dirname(DB_PATH), { recursive: true });

export const db = new DatabaseSync(DB_PATH);

db.exec(`
  PRAGMA journal_mode = WAL;
  PRAGMA busy_timeout = 3000;   -- moderate.js escribe desde otro proceso

  CREATE TABLE IF NOT EXISTS users (
    id          TEXT PRIMARY KEY,
    email       TEXT UNIQUE NOT NULL,
    password_hash TEXT,                         -- scrypt "salt:hash" (autenticacion)
    public_key  TEXT,                           -- clave publica X25519 (base64). E2EE: el cliente la sube.
    email_verified INTEGER NOT NULL DEFAULT 0,  -- verificacion de email (codigo enviado por correo)
    verify_code TEXT,                           -- codigo de verificacion vigente
    verify_expires INTEGER,                      -- epoch ms de expiracion del codigo
    age_verified INTEGER NOT NULL DEFAULT 0,    -- verificacion de edad (requisito legal)
    age_method  TEXT,                           -- 'self_dob' | 'provider:<nombre>' (metodo de verificacion)
    wrapped_private_key TEXT,                   -- clave privada envuelta con la FRASE de recuperacion (E2EE)
    wrapped_private_key_pw TEXT,                -- clave privada envuelta con la CONTRASEÑA (login en otro dispositivo)
    pw_salt     TEXT,                           -- salt para derivar (en el cliente) la clave que envuelve con la contraseña
    created_at  INTEGER NOT NULL
  );

  -- Refresh tokens: se guarda SOLO el hash. Permite renovar el access token y revocar sesiones.
  CREATE TABLE IF NOT EXISTS refresh_tokens (
    token_hash  TEXT PRIMARY KEY,
    user_id     TEXT NOT NULL,
    expires_at  INTEGER NOT NULL,            -- epoch segundos
    created_at  INTEGER NOT NULL
  );

  -- Avisos: llaves que solo sirven para preguntar si hay algo nuevo (GET /news). Se guarda SOLO el hash.
  CREATE TABLE IF NOT EXISTS news_tokens (
    token_hash  TEXT PRIMARY KEY,
    user_id     TEXT NOT NULL,
    created_at  INTEGER NOT NULL
  );

  -- Llaves para recuperar la sesión en un móvil nuevo (src/restore.js). Solo la clave PÚBLICA; no abren fotos.
  CREATE TABLE IF NOT EXISTS restore_keys (
    id          TEXT PRIMARY KEY,
    user_id     TEXT NOT NULL,
    public_key  TEXT NOT NULL,               -- P-256, SPKI en base64
    origin      TEXT NOT NULL,               -- firma de la app que la creó
    created_at  INTEGER NOT NULL
  );
  CREATE INDEX IF NOT EXISTS restore_keys_user ON restore_keys (user_id);

  CREATE TABLE IF NOT EXISTS vaults (
    id           TEXT PRIMARY KEY,
    name         TEXT,                        -- nombre del grupo (ej. "Pareja", "Familia", "Equipo")
    status       TEXT NOT NULL DEFAULT 'active', -- active | pending_destroy | destroyed
    destroy_at   INTEGER,                     -- epoch ms cuando se ejecuta el borrado (ventana de gracia)
    destroyed_by TEXT,
    created_at   INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS vault_members (
    vault_id  TEXT NOT NULL,
    user_id   TEXT NOT NULL,
    PRIMARY KEY (vault_id, user_id)
  );

  -- E2EE: la DEK de la boveda, envuelta (sealed-box) con la clave publica de cada integrante.
  -- El servidor NUNCA ve la DEK en claro. Borrar todas las filas = crypto-shred (irrecuperable).
  CREATE TABLE IF NOT EXISTS vault_keys (
    vault_id    TEXT NOT NULL,
    user_id     TEXT NOT NULL,
    wrapped_dek TEXT NOT NULL,                 -- DEK sellada para la clave publica del user (base64)
    PRIMARY KEY (vault_id, user_id)
  );

  CREATE TABLE IF NOT EXISTS invites (
    code      TEXT PRIMARY KEY,
    vault_id  TEXT NOT NULL,
    inviter   TEXT NOT NULL,
    used      INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS items (
    id          TEXT PRIMARY KEY,
    vault_id    TEXT NOT NULL,
    uploader    TEXT NOT NULL,
    blob_path   TEXT NOT NULL,
    mime        TEXT NOT NULL DEFAULT 'image/jpeg',
    status      TEXT NOT NULL DEFAULT 'pending', -- sin uso: ver statusFor en server.js
    delete_at   INTEGER,                         -- epoch ms del borrado diferido (ventana de gracia); NULL = no programado
    deleted_by  TEXT,                            -- quién pidió el borrado (solo esa persona puede cancelar)
    created_at  INTEGER NOT NULL
  );

  -- Confirmaciones: una foto pasa a 'shared' solo cuando TODOS los integrantes la marcan como intima.
  CREATE TABLE IF NOT EXISTS item_confirmations (
    item_id  TEXT NOT NULL,
    user_id  TEXT NOT NULL,
    PRIMARY KEY (item_id, user_id)
  );

  -- Avisos de captura de pantalla: cuando iOS detecta una captura, se registra para avisar al grupo.
  -- Cadena de claves: al rotar, la DEK anterior se guarda cifrada con la nueva (AES-GCM, formato de foto).
  -- Con la DEK vigente se recorren hacia atrás todas las anteriores; quien salió no tiene la nueva.
  CREATE TABLE IF NOT EXISTS vault_key_chain (
    vault_id     TEXT NOT NULL,
    version      INTEGER NOT NULL,             -- versión de la DEK que cifra wrapped_prev
    wrapped_prev TEXT NOT NULL,                -- DEK(version-1) cifrada con DEK(version), base64
    created_at   INTEGER NOT NULL,
    PRIMARY KEY (vault_id, version)
  );

  -- Quién sacó a quién (o quién salió). Lo ve todo el grupo.
  CREATE TABLE IF NOT EXISTS vault_events (
    vault_id    TEXT NOT NULL,
    kind        TEXT NOT NULL,                 -- removed | left | joined
    actor       TEXT NOT NULL,
    target      TEXT NOT NULL,
    target_name TEXT,                          -- nombre visible de quien se fue (ya no está en el grupo)
    created_at  INTEGER NOT NULL
  );

  -- Denuncias. El servidor no puede ver las fotos: guarda quién denuncia, a quién, el motivo y lo que escriba.
  CREATE TABLE IF NOT EXISTS reports (
    id          TEXT PRIMARY KEY,
    reporter    TEXT,                          -- NULL si después borró su cuenta
    target      TEXT NOT NULL,
    vault_id    TEXT NOT NULL,
    item_id     TEXT,                          -- NULL = se denuncia a la persona, no una foto
    reason      TEXT NOT NULL,
    details     TEXT,
    status      TEXT NOT NULL DEFAULT 'open',  -- open | closed
    created_at  INTEGER NOT NULL
  );

  -- Bloqueos: quien bloquea y quien está bloqueado no pueden volver a coincidir en un grupo.
  CREATE TABLE IF NOT EXISTS blocks (
    user_id      TEXT NOT NULL,
    blocked_id   TEXT NOT NULL,
    blocked_name TEXT,                         -- como se llamaba al bloquearla, para reconocerla en la lista
    created_at   INTEGER NOT NULL,
    PRIMARY KEY (user_id, blocked_id)
  );

  CREATE TABLE IF NOT EXISTS screenshot_alerts (
    vault_id   TEXT NOT NULL,
    user_id    TEXT NOT NULL,
    created_at INTEGER NOT NULL
  );
`);

// --- Migraciones automaticas: agrega columnas nuevas a bases ya existentes (sin perder datos). ---
function ensureColumn(table, column, definition) {
  const cols = db.prepare(`PRAGMA table_info(${table})`).all().map(c => c.name);
  if (!cols.includes(column)) db.exec(`ALTER TABLE ${table} ADD COLUMN ${column} ${definition}`);
}
ensureColumn("users", "password_hash", "TEXT");
ensureColumn("users", "public_key", "TEXT");
ensureColumn("users", "age_verified", "INTEGER NOT NULL DEFAULT 0");
ensureColumn("users", "age_method", "TEXT");
ensureColumn("users", "wrapped_private_key", "TEXT");
ensureColumn("users", "wrapped_private_key_pw", "TEXT");
ensureColumn("users", "pw_salt", "TEXT");
ensureColumn("users", "email_verified", "INTEGER NOT NULL DEFAULT 0");
ensureColumn("users", "verify_code", "TEXT");
ensureColumn("users", "verify_expires", "INTEGER");
ensureColumn("users", "display_name", "TEXT");
ensureColumn("users", "delete_code", "TEXT");        // código para borrar la cuenta desde la web
ensureColumn("users", "delete_expires", "INTEGER");
ensureColumn("users", "terms_version", "TEXT");      // términos de uso aceptados (fecha de la versión) y cuándo
ensureColumn("users", "terms_at", "INTEGER");
ensureColumn("users", "attempt_hash", "TEXT");       // contraseña del último registro que no creó nada (nunca da acceso)
ensureColumn("users", "suspended_at", "INTEGER");    // cuenta suspendida por incumplir los términos (src/moderate.js)
ensureColumn("vaults", "name", "TEXT");
ensureColumn("items", "delete_at", "INTEGER");
ensureColumn("items", "deleted_by", "TEXT");
ensureColumn("invites", "join_hash", "TEXT");     // SHA-256 de la prueba que da quien tiene el código completo (ver /pair/accept)
ensureColumn("invites", "wrapped_key", "TEXT");   // DEK del grupo envuelta con el secreto del código (el secreto nunca llega al servidor)
// Rotación de la clave del grupo al sacar a alguien (ver docs/E2EE-SPEC.md, «Sacar a un integrante»).
ensureColumn("vaults", "key_version", "INTEGER NOT NULL DEFAULT 0");   // versión de la DEK vigente
ensureColumn("vaults", "rekey_needed", "INTEGER NOT NULL DEFAULT 0");  // 1 = alguien salió y falta rotar la DEK
ensureColumn("vaults", "created_by", "TEXT");                          // quién creó el grupo (solo grupos nuevos)
ensureColumn("items", "key_version", "INTEGER NOT NULL DEFAULT 0");    // con qué versión de la DEK se cifró
ensureColumn("items", "thumb_path", "TEXT");                           // miniatura, también cifrada; NULL = no tiene

// v27: ya no se guarda la clave privada envuelta con la contraseña (quien controle el servidor podía
// abrirla al ver la contraseña en el login). Se borra la que hubiera; la recuperación es solo por frase.
db.exec("UPDATE users SET wrapped_private_key_pw = NULL, pw_salt = NULL WHERE wrapped_private_key_pw IS NOT NULL OR pw_salt IS NOT NULL");

export default db;
