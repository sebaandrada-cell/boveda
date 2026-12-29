// Última versión del APK: la pregunta el servidor, la guarda, no repite lo que no parezca una versión y aguanta cortes.
import http from "node:http"; import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "version-"));
let responde = () => [200, { tag_name: "v0.28.0" }], veces = 0;
const gh = http.createServer((_q, r) => { veces++; const [s, b] = responde(); r.statusCode = s; r.end(typeof b === "string" ? b : JSON.stringify(b)); }).listen(0);
await new Promise(r => gh.once("listening", r));
Object.assign(process.env, { DB_PATH: path.join(tmp, "t.db"), BLOB_DIR: path.join(tmp, "b"), JWT_SECRET: "s", NODE_ENV: "test",
  APK_LATEST_URL: `http://127.0.0.1:${gh.address().port}/`, APK_LATEST_TTL_MS: "300" });
const { app } = await import("../src/server.js");
const srv = app.listen(0); await new Promise(r => srv.once("listening", r));
const pide = async () => (await fetch(`http://127.0.0.1:${srv.address().port}/app/latest`)).json();
const caduca = () => new Promise(r => setTimeout(r, 350));
let ok = 0; const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); console.log("  ✓ " + n); ok++; };
try {
  const varias = await Promise.all([pide(), pide(), pide()]);
  t("dice la versión sin la v y sin sesión", varias.every(x => x.version === "0.28.0" && Object.keys(x).length === 1));
  t("varias a la vez preguntan una sola vez", veces === 1);
  await pide(); t("mientras vale no vuelve a preguntar", veces === 1);
  for (const [n, f] of [["un error", () => [500, "x"]], ["algo que no es JSON", () => [200, "hola"]], ["una etiqueta rara", () => [200, { tag_name: "v1.0.0-https://mal" }]], ["sin etiqueta", () => [200, null]]]) {
    responde = f; await caduca(); t(`con ${n} se queda la última conocida`, (await pide()).version === "0.28.0");
  }
  responde = () => [200, { tag_name: "v0.29.0" }]; await caduca(); t("coge la nueva", (await pide()).version === "0.29.0");
  console.log(`version: ${ok} bien`); process.exit(0);
} catch (e) { console.error(e); process.exit(1); }
