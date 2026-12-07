// ratelimit.js — Límites de abuso en memoria, sin dependencias.
//
// Ventana fija por clave (IP, email o usuario). Es válido para UNA sola instancia del backend
// (el despliegue actual: una máquina). Si algún día hay varias réplicas, hay que mover los
// contadores a un almacén compartido o poner el límite en el borde (Cloudflare, Caddy).
//
// Se desactiva con NODE_ENV=test (los tests lanzan muchas peticiones desde 127.0.0.1) salvo que
// se defina RATE_LIMIT_FORCE=1.

import crypto from "node:crypto";

const MAX_KEYS = 100_000; // tope de claves en memoria: evita que un atacante llene la RAM
const buckets = new Map(); // clave -> { n, reset }

const enabled = () => process.env.NODE_ENV !== "test" || process.env.RATE_LIMIT_FORCE === "1";

function purgeExpired(t) {
  for (const [k, b] of buckets) if (b.reset <= t) buckets.delete(k);
}

// Cuenta un golpe contra `key`. Devuelve { ok, retryAfter } (segundos).
function hit(key, windowMs, max) {
  const t = Date.now();
  let b = buckets.get(key);
  if (!b || b.reset <= t) {
    if (buckets.size >= MAX_KEYS) {
      purgeExpired(t);
      // Si sigue lleno, se descarta la clave más antigua (orden de inserción del Map).
      if (buckets.size >= MAX_KEYS) buckets.delete(buckets.keys().next().value);
    }
    b = { n: 0, reset: t + windowMs };
    buckets.set(key, b);
  }
  b.n++;
  return { ok: b.n <= max, retryAfter: Math.max(1, Math.ceil((b.reset - t) / 1000)) };
}

setInterval(() => purgeExpired(Date.now()), 60_000).unref();

// limit({ name, windowMs, max, key })  -> middleware de Express.
// `key(req)` devuelve la clave a contar (por defecto, la IP). Si devuelve null no cuenta.
export function limit({ name, windowMs, max, key = (req) => req.ip }) {
  return (req, res, next) => {
    if (!enabled()) return next();
    const k = key(req);
    if (k == null) return next();
    const r = hit(`${name}:${k}`, windowMs, max);
    if (!r.ok) {
      res.setHeader("Retry-After", String(r.retryAfter));
      return res.status(429).json({ error: "too_many_requests", retryAfter: r.retryAfter });
    }
    next();
  };
}

// Clave por email normalizado (para frenar la fuerza bruta repartida entre muchas IPs).
export const byEmail = (req) => {
  const e = req.body && typeof req.body.email === "string" ? req.body.email.trim().toLowerCase() : "";
  return e ? e.slice(0, 254) : null;
};

// Clave por usuario autenticado (el middleware auth ya puso req.user).
export const byUser = (req) => (req.user ? req.user.id : null);

// Comparación de secretos en tiempo constante (hash de ambos lados para igualar longitudes).
export function sameSecret(a, b) {
  const h = (s) => crypto.createHash("sha256").update(String(s)).digest();
  return crypto.timingSafeEqual(h(a), h(b));
}

// Rechaza pronto los cuerpos demasiado grandes y los POST con transferencia en trozos
// (sin Content-Length) antes de que Express empiece a leerlos.
export function bodyGuard(limitFor) {
  return (req, res, next) => {
    if (!["POST", "PUT", "PATCH"].includes(req.method)) return next();
    if (req.headers["transfer-encoding"] && req.headers["content-length"] == null)
      return res.status(411).json({ error: "length_required" });
    const len = Number(req.headers["content-length"] || 0);
    if (!Number.isFinite(len) || len < 0) return res.status(400).json({ error: "bad_content_length" });
    if (len > limitFor(req)) return res.status(413).json({ error: "payload_too_large" });
    next();
  };
}

// Solo para tests: vacía los contadores.
export const _resetForTests = () => buckets.clear();
