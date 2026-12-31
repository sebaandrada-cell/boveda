// servidor.mjs — Entorno de pruebas para la app Android: el backend de verdad (en modo producción y con la base
// vacía), un buzón SMTP local que recibe sus correos y otra persona que se maneja por HTTP.
// Todo corre dentro del runner: ni usa secretos ni toca el servidor de producción. Uso: servidor.mjs FOTO.jpg MINIATURA.jpg
import crypto from "node:crypto"; import fs from "node:fs"; import http from "node:http"; import net from "node:net";
import os from "node:os"; import path from "node:path"; import { spawn } from "node:child_process"; import { DatabaseSync } from "node:sqlite";
import * as cc from "../../backend/reference/clientcrypto.mjs";

const FOTO = fs.readFileSync(process.argv[2]), MINI = process.argv[3] && fs.readFileSync(process.argv[3]);
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "prueba-"));
const DB_PATH = path.join(tmp, "t.db"), BLOB_DIR = path.join(tmp, "blobs");
const REPORT_EMAIL = "denuncias@example.com";

// --- buzón SMTP mínimo: guarda cada correo ya descodificado ---
const correos = [];
function guarda(to, raw) {
  const [head, ...resto] = raw.split("\r\n\r\n"); let cuerpo = resto.join("\r\n\r\n");
  const cte = /content-transfer-encoding:\s*(\S+)/i.exec(head)?.[1]?.toLowerCase();
  if (cte === "base64") cuerpo = Buffer.from(cuerpo, "base64").toString();
  if (cte === "quoted-printable") cuerpo = Buffer.from(cuerpo.replace(/=\r\n/g, "")
    .replace(/=([0-9A-F]{2})/g, (_, h) => String.fromCharCode(parseInt(h, 16))), "latin1").toString();
  const asunto = (/^subject:\s*((?:.*)(?:\r\n[ \t].*)*)/im.exec(head)?.[1] || "").replace(/\r\n[ \t]/g, "")
    .replace(/\?=\s*=\?/g, "?==?").replace(/=\?utf-8\?([bq])\?(.*?)\?=/gi, (_, m, t) => m.toLowerCase() === "b" ? Buffer.from(t, "base64").toString()
      : Buffer.from(t.replace(/_/g, " ").replace(/=([0-9A-F]{2})/g, (_, h) => String.fromCharCode(parseInt(h, 16))), "latin1").toString());
  correos.push({ para: to, asunto, cuerpo });
}
net.createServer(s => {
  let buf = "", datos = false, to = "";
  s.write("220 pruebas\r\n"); s.on("error", () => {});
  s.on("data", d => {
    buf += d.toString("latin1");
    for (;;) {
      if (datos) {
        const f = buf.indexOf("\r\n.\r\n"); if (f < 0) return;
        guarda(to, Buffer.from(buf.slice(0, f), "latin1").toString()); buf = buf.slice(f + 5); datos = false; s.write("250 ok\r\n"); continue;
      }
      const f = buf.indexOf("\r\n"); if (f < 0) return;
      const l = buf.slice(0, f); buf = buf.slice(f + 2);
      if (/^rcpt to:/i.test(l)) to = /<(.*?)>/.exec(l)[1];
      if (/^data/i.test(l)) { datos = true; s.write("354 adelante\r\n"); } else if (/^quit/i.test(l)) s.end("221 adios\r\n"); else s.write("250 ok\r\n");
    }
  });
}).listen(2525, "127.0.0.1");

// --- en lugar de GitHub: la última versión publicada del APK. De entrada, una más vieja que la que se prueba ---
let publicada = "0.1.0";
http.createServer((_q, r) => r.end(JSON.stringify({ tag_name: "v" + publicada }))).listen(3003, "127.0.0.1");

// --- backend en modo producción, detrás de un pase que apunta cada petición ---
const back = spawn(process.execPath, ["--experimental-sqlite", "src/server.js"], { cwd: new URL("../../backend/", import.meta.url), stdio: "inherit",
  env: { ...process.env, NODE_ENV: "production", PORT: "3002", HOST: "127.0.0.1", DB_PATH, BLOB_DIR, SMTP_HOST: "127.0.0.1", SMTP_PORT: "2525",
    MASTER_KEY: crypto.randomBytes(32).toString("hex"), JWT_SECRET: crypto.randomBytes(32).toString("hex"), REPORT_EMAIL,
    APK_LATEST_URL: "http://127.0.0.1:3003/", APK_LATEST_TTL_MS: "1" } });
back.on("exit", c => { console.log("el backend se ha parado", c); process.exit(1); });
const peticiones = [];
http.createServer((q, r) => {
  const p = http.request({ port: 3002, host: "127.0.0.1", method: q.method, path: q.url, headers: q.headers }, x => {
    peticiones.push(`${q.method} ${q.url.split("?")[0]} ${x.statusCode}`); r.writeHead(x.statusCode, x.headers); x.pipe(r);
  });
  p.on("error", () => { r.statusCode = 502; r.end(); }); q.pipe(p);
}).listen(3000, "0.0.0.0");
for (let i = 0; ; i++) {
  try { if ((await fetch("http://127.0.0.1:3000/health")).ok) break; } catch {}
  if (i > 60) throw new Error("el backend no arranca"); await new Promise(r => setTimeout(r, 500));
}
const db = new DatabaseSync(DB_PATH);

async function api(m, p, tok, body) {
  const raw = Buffer.isBuffer(body), h = { "Content-Type": raw ? "application/octet-stream" : "application/json" };
  if (tok) h.Authorization = "Bearer " + tok;
  if (raw) h["X-Key-Version"] = "0";
  const r = await fetch("http://127.0.0.1:3002" + p, { method: m, headers: h, body: raw ? body : body && JSON.stringify(body) });
  const d = await r.json();
  if (!r.ok) throw new Error(`${m} ${p} ${r.status} ${JSON.stringify(d)}`);
  return d;
}
async function correo(para, desde = 0) {
  for (let i = 0; i < 40; i++) {
    const c = correos.filter(x => x.para === para)[desde]; if (c) return { ...c, codigo: /\b\d{6}\b/.exec(c.cuerpo)?.[0] };
    await new Promise(r => setTimeout(r, 500));
  }
  throw new Error(`no llega el correo ${desde} de ${para}`);
}
// La clave del grupo y el código largo, igual que InviteKey.kt.
const hmac = (k, d) => crypto.createHmac("sha256", k).update(d).digest();
const A = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
const claveDe = (secret, id) => hmac(hmac("AppParejas-invite-wrap-v1", secret), Buffer.concat([Buffer.from(id), Buffer.from([1])]));
// La prueba de que se tiene el código completo; quien invita sube su SHA-256.
const pruebaDe = (secret, id) => hmac(hmac("AppParejas-invite-join-v1", secret), Buffer.concat([Buffer.from(id), Buffer.from([1])]));
function secretoDe(code) {
  const bits = [...code.slice(8)].map(c => A.indexOf(c).toString(2).padStart(5, "0")).join("");
  return Buffer.from(bits.match(/.{8}/g).map(b => parseInt(b, 2)));
}
function abrir(blob, code) {
  const id = code.slice(0, 8), secret = secretoDe(code);
  return cc.decryptPhoto(claveDe(secret, id), (b => Buffer.concat([b.subarray(0, 12), b.subarray(-16), b.subarray(12, -16)]))(Buffer.from(blob, "base64")));
}

const S = {}, items = () => db.prepare("SELECT * FROM items ORDER BY created_at").all();
const acciones = {
  async publica({ version }) { publicada = version; return {}; },
  async correo({ para, n }) { return correo(para, Number(n || 0)); },
  // Lucía se registra, entra con el código largo y sube una foto que ella ya da por buena.
  async entra({ codigo }) {
    const email = "lucia@example.com", kp = cc.generateKeypair();
    await api("POST", "/auth/register", null, { email, password: "ejemplo-1234", birthDate: "1990-01-01", publicKey: kp.publicKeyB64, name: "Lucía" });
    const v = await api("POST", "/auth/verify", null, { email, code: (await correo(email)).codigo });
    Object.assign(S, { tok: v.token, id: v.userId, pub: kp.publicKeyB64 });
    S.dek = abrir((await api("GET", "/pair/invite-key/" + codigo.slice(0, 8), S.tok)).inviteKey, codigo);
    S.vid = (await api("POST", "/pair/accept", S.tok, { code: codigo.slice(0, 8),
      proof: pruebaDe(secretoDe(codigo), codigo.slice(0, 8)).toString("base64") })).vaultId;
    await api("POST", "/vault/keys?vaultId=" + S.vid, S.tok, { forUserId: S.id, wrappedDek: cc.seal(S.dek, kp.publicKeyB64), keyVersion: 0 });
    return api("POST", "/vault/items?vaultId=" + S.vid, S.tok, cc.encryptPhoto(S.dek, FOTO));
  },
  // Lucía sube otra foto, esta con miniatura. La miniatura es de otro color: así se sabe cuál de las dos se está viendo.
  // La primera que subió pasa a ser de hace tres días.
  async sube() {
    db.prepare("UPDATE items SET created_at = created_at - 3 * 86400000 WHERE id = (SELECT id FROM items WHERE uploader = ? ORDER BY created_at LIMIT 1)").run(S.id);
    const { itemId } = await api("POST", "/vault/items?vaultId=" + S.vid, S.tok, cc.encryptPhoto(S.dek, FOTO));
    await api("POST", `/vault/items/${itemId}/thumb?vaultId=${S.vid}`, S.tok, cc.encryptPhoto(S.dek, MINI));
    return { id: itemId };
  },
  // Lucía sube una foto más, sin tocar nada de lo anterior.
  async novedad() { return api("POST", "/vault/items?vaultId=" + S.vid, S.tok, cc.encryptPhoto(S.dek, FOTO)); },
  // Otro grupo, creado por Lucía. Devuelve su código largo.
  async grupo({ nombre }) {
    const { vaultId, inviteCode: id } = await api("POST", "/vaults", S.tok, { name: nombre }), dek = cc.newDEK();
    await api("POST", "/vault/keys?vaultId=" + vaultId, S.tok, { forUserId: S.id, wrappedDek: cc.seal(dek, S.pub), keyVersion: 0 });
    const secret = hmac(dek, "AppParejas-invite-secret-v1|" + id).subarray(0, 10);
    const b = cc.encryptPhoto(claveDe(secret, id), dek);   // iv|tag|ct; la invitación va como iv|ct|tag
    await api("POST", `/vaults/${vaultId}/invite/key`, S.tok, { code: id, keyVersion: 0,
      joinHash: crypto.createHash("sha256").update(pruebaDe(secret, id)).digest("base64"),
      wrappedKey: Buffer.concat([b.subarray(0, 12), b.subarray(28), b.subarray(12, 28)]).toString("base64") });
    const bits = [...secret].map(x => x.toString(2).padStart(8, "0")).join("");
    return { codigo: id + bits.match(/.{5}/g).map(x => A[parseInt(x, 2)]).join("") };
  },
  // Lucía da por buenas las fotos del grupo y comprueba que las que subió el móvil se abren con la clave del grupo.
  async confirma() {
    const fotos = [];
    for (const i of items().filter(i => i.uploader !== S.id)) {
      const { status } = await api("POST", `/vault/items/${i.id}/confirm?vaultId=${S.vid}`, S.tok);
      const r = await fetch(`http://127.0.0.1:3002/vault/items/${i.id}/content?vaultId=${S.vid}`, { headers: { Authorization: "Bearer " + S.tok } });
      const blob = Buffer.from(await r.arrayBuffer()), jpg = cc.decryptPhoto(S.dek, blob);
      const m = await fetch(`http://127.0.0.1:3002/vault/items/${i.id}/thumb?vaultId=${S.vid}`, { headers: { Authorization: "Bearer " + S.tok } });
      const mini = m.ok ? cc.decryptPhoto(S.dek, Buffer.from(await m.arrayBuffer())) : null;
      fotos.push({ mini: mini?.subarray(0, 2).toString("hex") === "ffd8" ? mini.length : 0, status, enClaro: blob.includes(jpg.subarray(0, 64)), jpg: jpg.subarray(0, 2).toString("hex") === "ffd8", bytes: jpg.length });
    }
    return { fotos };
  },
  async estado({ email }) {
    const u = db.prepare("SELECT * FROM users WHERE email = ?").get(email);
    return { restaurar: u ? db.prepare("SELECT COUNT(*) c FROM restore_keys WHERE user_id=?").get(u.id).c : 0, llaves: u ? db.prepare("SELECT COUNT(*) c FROM news_tokens WHERE user_id=?").get(u.id).c : 0, existe: !!u, verificado: !!u?.email_verified, terminos: u?.terms_version ?? null, copia: !!u?.wrapped_private_key, sesiones: u ? db.prepare("SELECT COUNT(*) c FROM refresh_tokens WHERE user_id=?").get(u.id).c : 0,
      cuentas: db.prepare("SELECT COUNT(*) c FROM users").get().c, fotos: items().length, miniaturas: items().filter(i => i.thumb_path).length, fotosSuyas: items().filter(i => i.uploader !== S.id).length,
      archivos: fs.existsSync(BLOB_DIR) ? fs.readdirSync(BLOB_DIR, { recursive: true, withFileTypes: true }).filter(f => f.isFile()).length : 0,
      integrantes: db.prepare("SELECT COUNT(DISTINCT user_id) c FROM vault_members").get().c, denuncias: db.prepare("SELECT reason, details, item_id IS NOT NULL foto, target = ? aLucia FROM reports").all(S.id ?? "") };
  },
  // Un álbum presentable para las capturas de la ficha de Play: fotos de Lucía y de la dueña del móvil, de varios días.
  async album({ carpeta, email }) {
    const yo = (await api("POST", "/auth/login", null, { email, password: "ejemplo-1234" })).token;
    for (const { id } of items()) { db.prepare("DELETE FROM item_confirmations WHERE item_id = ?").run(id); db.prepare("DELETE FROM items WHERE id = ?").run(id); }   // las de un solo color
    const fotos = fs.readdirSync(carpeta).filter(f => !f.includes("mini")).sort(), dias = [0, 0, 0, 0, 0, 1, 1, 1, 1, 4, 4, 4];
    for (const [i, f] of fotos.entries()) {
      const tok = i % 3 === 1 ? yo : S.tok, lee = (n) => cc.encryptPhoto(S.dek, fs.readFileSync(path.join(carpeta, n)));
      const { itemId } = await api("POST", "/vault/items?vaultId=" + S.vid, tok, lee(f));
      await api("POST", `/vault/items/${itemId}/thumb?vaultId=${S.vid}`, tok, lee(f.replace(".jpg", ".mini.jpg")));
      for (const t of [yo, S.tok]) await api("POST", `/vault/items/${itemId}/confirm?vaultId=${S.vid}`, t);
      db.prepare("UPDATE items SET created_at = created_at - ? WHERE id = ?").run((dias[i] ?? 4) * 86400000 + i * 60000, itemId);
    }
    return { fotos: fotos.length };
  },
  // La lista de grupos de las capturas: nombres en el idioma que toca, más gente en dos de ellos y novedades en el segundo.
  async presenta({ nombres }) {
    const grupos = db.prepare("SELECT id FROM vaults ORDER BY created_at").all().map(v => v.id), gente = [2, 4, 5];
    db.prepare("UPDATE vault_events SET created_at = created_at - 5 * 86400000").run();
    for (const [i, nombre] of nombres.split("|").entries()) {
      db.prepare("UPDATE vaults SET name = ? WHERE id = ?").run(nombre, grupos[i]);
      for (let n = 2; n < gente[i]; n++) db.prepare("INSERT OR IGNORE INTO vault_members (vault_id, user_id) VALUES (?, ?)").run(grupos[i], "ejemplo-" + n);
    }
    db.prepare("INSERT INTO vault_events (vault_id, kind, actor, target, created_at) VALUES (?, 'joined', 'ejemplo-2', 'ejemplo-2', ?)").run(grupos[1], Date.now());
    return { grupos: grupos.length };
  },
  async peticiones() { return { lista: peticiones }; },
};
http.createServer(async (q, r) => {
  const u = new URL(q.url, "http://x");
  try { r.end(JSON.stringify(await acciones[u.pathname.slice(1)](Object.fromEntries(u.searchParams)) || {})); }
  catch (e) { console.error(e); r.statusCode = 500; r.end(String(e.message)); }
}).listen(3001, "127.0.0.1", () => console.log("listo"));
