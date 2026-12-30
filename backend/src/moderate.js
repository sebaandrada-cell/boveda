// moderate.js — Atender denuncias desde la terminal del servidor (no hay panel ni ruta web para esto).
//   docker compose exec backend node --experimental-sqlite src/moderate.js list
//   … close <denuncia> | suspend <cuenta> | unsuspend <cuenta>
// Suspender cierra las sesiones de la cuenta y no la deja volver a entrar. No borra nada: sus fotos siguen en
// sus grupos, y cualquiera del grupo puede sacarla.
import { db } from "./db.js";

const [cmd, id] = process.argv.slice(2);
const date = (ms) => new Date(ms).toISOString().slice(0, 16).replace("T", " ");
const changed = (r, what) => { console.log(Number(r.changes) ? `Hecho: ${what}` : "No existe ese identificador."); if (!Number(r.changes)) process.exitCode = 1; };

if (cmd === "list") {
  const rows = db.prepare(`SELECT r.*, t.email AS target_email, t.suspended_at, u.email AS reporter_email FROM reports r
    LEFT JOIN users t ON t.id = r.target LEFT JOIN users u ON u.id = r.reporter WHERE r.status = 'open' ORDER BY r.created_at`).all();
  if (!rows.length) console.log("No hay denuncias abiertas.");
  // JSON.stringify: el comentario lo escribe cualquiera y podría traer secuencias de control para la terminal.
  for (const r of rows) console.log(`${r.id}  ${date(r.created_at)} UTC  ${r.reason}
  denunciado: ${r.target} ${r.target_email || "(cuenta borrada)"}${r.suspended_at ? " [suspendida]" : ""}
  denuncia:   ${r.reporter || "-"} ${r.reporter_email || "(cuenta borrada)"}
  grupo: ${r.vault_id}  foto: ${r.item_id || "-"}
  comentario: ${JSON.stringify(r.details || "")}\n`);
} else if (cmd === "close" && id) {
  changed(db.prepare("UPDATE reports SET status = 'closed' WHERE id = ?").run(id), "denuncia cerrada");
} else if (cmd === "suspend" && id) {
  const r = db.prepare("UPDATE users SET suspended_at = ? WHERE id = ?").run(Date.now(), id);
  db.prepare("DELETE FROM refresh_tokens WHERE user_id = ?").run(id);
  db.prepare("DELETE FROM news_tokens WHERE user_id = ?").run(id);
  db.prepare("DELETE FROM restore_keys WHERE user_id = ?").run(id);
  changed(r, "cuenta suspendida");
} else if (cmd === "unsuspend" && id) {
  changed(db.prepare("UPDATE users SET suspended_at = NULL WHERE id = ?").run(id), "cuenta activa otra vez");
} else {
  console.log("Uso: moderate.js list | close <denuncia> | suspend <cuenta> | unsuspend <cuenta>");
  process.exitCode = 1;
}
