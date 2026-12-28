// members.mjs — Anular invitaciones, sacar a un integrante, salir del grupo y rotar la clave (DEK).
// Clientes reales con cripto de referencia: comprueba que quien sale no puede abrir lo nuevo y que
// los que quedan siguen abriendo lo viejo a través de la cadena de claves.
import { codeFor } from "./codes.mjs";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
import * as cc from "../reference/clientcrypto.mjs";
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "members-"));
process.env.DB_PATH = path.join(tmp, "t.db"); process.env.BLOB_DIR = path.join(tmp, "b");
process.env.MASTER_KEY = "55".repeat(32); process.env.JWT_SECRET = "s"; process.env.NODE_ENV = "test";
const { app } = await import("../src/server.js"); const srv = app.listen(0); await new Promise(r => srv.once("listening", r));
const base = `http://127.0.0.1:${srv.address().port}`;
async function api(m, p, tok, { json, raw, headers = {} } = {}) {
  const h = { ...headers }; if (tok) h.Authorization = "Bearer " + tok; let b;
  if (json !== undefined) { h["Content-Type"] = "application/json"; b = JSON.stringify(json); }
  if (raw !== undefined) { h["Content-Type"] = "application/octet-stream"; b = raw; }
  const r = await fetch(base + p, { method: m, headers: h, body: b });
  const ct = r.headers.get("content-type") || "";
  return { status: r.status, data: ct.includes("json") ? await r.json() : Buffer.from(await r.arrayBuffer()) };
}
let ok = 0; const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); console.log("  ✓ " + n); ok++; };
async function mk(email, name) {
  const keys = cc.generateKeypair();
  const reg = await api("POST", "/auth/register", null, { json: { email, password: "pass1234", birthDate: "1990-01-01", publicKey: keys.publicKeyB64, name } });
  const ver = await api("POST", "/auth/verify", null, { json: { email, code: await codeFor(email) } });
  return { tok: ver.data.token, id: ver.data.userId, keys };
}
const openDek = (u, sealed) => cc.open(sealed, u.keys.privateKey, u.keys.publicKeyB64);

try {
  console.log("Miembros, invitaciones y rotación de clave\n");
  const a = await mk("a@x.com", "Ana"), b = await mk("b@x.com", "Beto"), c = await mk("c@x.com", "Caro"), x = await mk("x@x.com", "Xavi");
  const g = (await api("POST", "/vaults", a.tok, { json: { name: "G" } })).data; const vid = g.vaultId; const q = "?vaultId=" + vid;
  const dek0 = cc.newDEK();
  await api("POST", "/vault/keys" + q, a.tok, { json: { forUserId: a.id, wrappedDek: cc.seal(dek0, a.keys.publicKeyB64) } });

  // --- anular invitación ---
  const code1 = (await api("GET", `/vaults/${vid}/invite`, a.tok)).data.inviteCode;
  t("un no-miembro no puede anular el código", (await api("DELETE", `/vaults/${vid}/invite`, x.tok)).status === 404);
  const rv = await api("DELETE", `/vaults/${vid}/invite`, a.tok);
  t("un integrante anula el código", rv.status === 200 && rv.data.revoked === 1);
  t("el código anulado ya no sirve para unirse", (await api("POST", "/pair/accept", b.tok, { json: { code: code1 } })).status === 404);
  t("ni para pedir su clave", (await api("GET", "/pair/invite-key/" + code1, b.tok)).status === 404);
  const code2 = (await api("GET", `/vaults/${vid}/invite`, a.tok)).data.inviteCode;
  t("después se genera un código nuevo", code2 && code2 !== code1);

  // --- B y C entran y reciben la DEK ---
  for (const u of [b, c]) {
    await api("POST", "/pair/accept", u.tok, { json: { code: code2 } });
    t("dar acceso sin versión vale mientras la clave no rotó (apps viejas)",
      (await api("POST", "/vault/keys" + q, a.tok, { json: { forUserId: u.id, wrappedDek: cc.seal(dek0, u.keys.publicKeyB64) } })).status === 200);
  }
  const up = (u, dek, txt, ver) => api("POST", "/vault/items" + q, u.tok,
    { raw: cc.encryptPhoto(dek, Buffer.from(txt)), headers: ver === undefined ? {} : { "X-Key-Version": String(ver) } });
  const old = (await up(a, dek0, "foto-vieja")).data.itemId;
  for (const u of [b, c]) await api("POST", `/vault/items/${old}/confirm` + q, u.tok);
  const pend = (await up(a, dek0, "pendiente-de-beto", 0)).data.itemId;
  await api("POST", `/vault/items/${pend}/confirm` + q, c.tok);   // Beto no la acepta
  const deB = (await up(b, dek0, "foto-de-beto", 0)).data.itemId;
  const blobs = () => fs.readdirSync(process.env.BLOB_DIR).length;
  const antesDeSacar = blobs();

  // --- sacar a B ---
  t("nadie se saca a sí mismo por esta ruta", (await api("POST", `/vaults/${vid}/members/${a.id}/remove`, a.tok)).status === 400);
  t("un no-miembro no puede sacar a nadie", (await api("POST", `/vaults/${vid}/members/${b.id}/remove`, x.tok)).status === 404);
  t("no se saca a quien no está", (await api("POST", `/vaults/${vid}/members/${x.id}/remove`, a.tok)).status === 404);
  const rm = await api("POST", `/vaults/${vid}/members/${b.id}/remove`, c.tok);
  t("C saca a B", rm.status === 200 && rm.data.rekeyNeeded === true);
  t("B ya no ve el grupo", !(await api("GET", "/vaults", b.tok)).data.vaults.some(v => v.id === vid));
  t("B no puede bajar fotos", (await api("GET", `/vault/items/${old}/content` + q, b.tok)).status === 410);
  t("B no puede pedir la clave", (await api("GET", "/vault/key" + q, b.tok)).status === 410);
  t("el código de invitación se anuló al sacarla", (await api("POST", "/pair/accept", x.tok, { json: { code: code2 } })).status === 404);
  let V = (await api("GET", "/vault" + q, a.tok)).data;
  t("el grupo ve quién sacó a quién", V.events[0].kind === "removed" && V.events[0].by === c.id && V.events[0].userId === b.id && V.events[0].name === "Beto");
  t("el grupo queda pendiente de rotar", V.vault.rekeyNeeded === true && V.vault.keyVersion === 0);
  t("la foto que B nunca aceptó la sigue viendo quien sí", V.items.find(i => i.id === pend).status === "shared" &&
    (await api("GET", `/vault/items/${pend}/content` + q, c.tok)).status === 200);
  t("las fotos que subió B se borran para todos", !V.items.some(i => i.uploader === b.id) &&
    (await api("GET", `/vault/items/${deB}/content` + q, a.tok)).status !== 200);
  t("y su archivo cifrado también desaparece, solo el suyo", blobs() === antesDeSacar - 1);
  t("las fotos de los demás siguen", V.items.some(i => i.id === old) && V.items.some(i => i.id === pend));
  t("sin rotar no se suben fotos", (await up(a, dek0, "nueva", 0)).status === 409);
  const codeR = (await api("GET", `/vaults/${vid}/invite`, a.tok)).data.inviteCode;
  t("ni se sube la clave de un código con la DEK vieja", (await api("POST", `/vaults/${vid}/invite/key`, a.tok, { json: { code: codeR, wrappedKey: "y" } })).data.error === "rekey_required");

  // --- rotar ---
  const dek1 = cc.newDEK();
  const keysFor = (us, d) => us.map(u => ({ userId: u.id, wrappedDek: cc.seal(d, u.keys.publicKeyB64) }));
  const prevWrapped = cc.wrapPrevKey(dek1, dek0);
  t("rotar exige la versión vigente", (await api("POST", "/vault/rotate" + q, a.tok, { json: { fromVersion: 5, keys: keysFor([a, c], dek1), prevWrapped } })).status === 409);
  t("rotar no puede dejar fuera a quien tenía la clave", (await api("POST", "/vault/rotate" + q, a.tok, { json: { fromVersion: 0, keys: keysFor([a], dek1), prevWrapped } })).data.error === "members_changed");
  t("rotar no puede dar la clave a quien ya no está", (await api("POST", "/vault/rotate" + q, a.tok, { json: { fromVersion: 0, keys: keysFor([a, c, b], dek1), prevWrapped } })).status === 409);
  t("B no puede rotar", (await api("POST", "/vault/rotate" + q, b.tok, { json: { fromVersion: 0, keys: keysFor([a, c], dek1), prevWrapped } })).status === 404);
  const rot = await api("POST", "/vault/rotate" + q, a.tok, { json: { fromVersion: 0, keys: keysFor([a, c], dek1), prevWrapped } });
  t("A rota la clave a la versión 1", rot.status === 200 && rot.data.keyVersion === 1);
  t("una segunda rotación a la vez recibe 409", (await api("POST", "/vault/rotate" + q, c.tok, { json: { fromVersion: 0, keys: keysFor([a, c], cc.newDEK()), prevWrapped } })).status === 409);

  // --- después de rotar ---
  const myKey = (await api("GET", "/vault/key" + q, c.tok)).data;
  const cDek = openDek(c, myKey.wrappedDek);
  t("C recibe la DEK nueva", myKey.keyVersion === 1 && cDek.equals(dek1));
  t("subir sin versión (app vieja) ya no vale", (await up(a, dek0, "vieja-app")).status === 409);
  t("subir con la versión anterior no vale", (await up(a, dek0, "stale", 0)).status === 409);
  const fresh = (await up(a, dek1, "foto-nueva", 1)).data.itemId;
  await api("POST", `/vault/items/${fresh}/confirm` + q, c.tok);
  V = (await api("GET", "/vault" + q, c.tok)).data;
  t("las fotos dicen con qué versión se cifraron", V.items.find(i => i.id === old).keyVersion === 0 && V.items.find(i => i.id === fresh).keyVersion === 1);
  const blobNew = (await api("GET", `/vault/items/${fresh}/content` + q, c.tok)).data;
  t("C abre la foto nueva", cc.decryptPhoto(cDek, blobNew).toString() === "foto-nueva");
  let bOpened = true; try { cc.decryptPhoto(dek0, blobNew); } catch { bOpened = false; }
  t("con la DEK que B conocía, la foto nueva NO se abre (aunque consiga el blob)", !bOpened);
  const chain = (await api("GET", "/vault/key/chain" + q, c.tok)).data;
  const back = cc.unwrapPrevKey(cDek, chain.chain.find(e => e.version === 1).wrappedPrev);
  const blobOld = (await api("GET", `/vault/items/${old}/content` + q, c.tok)).data;
  t("C abre la foto vieja bajando por la cadena de claves", cc.decryptPhoto(back, blobOld).toString() === "foto-vieja");
  t("B no puede leer la cadena", (await api("GET", "/vault/key/chain" + q, b.tok)).status === 410);
  t("dar acceso con la versión anterior no vale", (await api("POST", "/vault/keys" + q, a.tok, { json: { forUserId: a.id, wrappedDek: "x", keyVersion: 0 } })).status === 409);
  t("rotar sin que nadie haya salido no vale", (await api("POST", "/vault/rotate" + q, a.tok, { json: { fromVersion: 1, keys: keysFor([a, c], cc.newDEK()), prevWrapped } })).data.error === "no_rekey_needed");

  // --- B vuelve con un código nuevo: espera la clave como cualquiera ---
  const code3 = (await api("GET", `/vaults/${vid}/invite`, a.tok)).data.inviteCode;
  t("subir la clave del código con versión vieja no vale", (await api("POST", `/vaults/${vid}/invite/key`, a.tok, { json: { code: code3, wrappedKey: "w", keyVersion: 0 } })).status === 409);
  t("con la versión vigente sí", (await api("POST", `/vaults/${vid}/invite/key`, a.tok, { json: { code: code3, wrappedKey: "w", keyVersion: 1 } })).status === 200);

  // --- C sale por su cuenta ---
  const deC = (await up(c, dek1, "foto-de-caro", 1)).data.itemId;
  t("deletePhotos tiene que ser true o false", (await api("POST", `/vaults/${vid}/leave`, c.tok, { json: { deletePhotos: "no" } })).status === 400);
  const lv = await api("POST", `/vaults/${vid}/leave`, c.tok);
  t("C sale del grupo", lv.status === 200 && lv.data.vaultDeleted === false);
  V = (await api("GET", "/vault" + q, a.tok)).data;
  t("salir sin decir nada (apps viejas) deja sus fotos", V.items.some(i => i.id === deC));
  t("queda registrado que salió", V.events[0].kind === "left" && V.events[0].userId === c.id);
  t("y el grupo vuelve a pedir rotar", V.vault.rekeyNeeded === true);
  const dek2 = cc.newDEK();
  t("A rota sola", (await api("POST", "/vault/rotate" + q, a.tok, { json: { fromVersion: 1, keys: keysFor([a], dek2), prevWrapped: cc.wrapPrevKey(dek2, dek1) } })).data.keyVersion === 2);
  const ch2 = (await api("GET", "/vault/key/chain" + q, a.tok)).data.chain;
  const d1 = cc.unwrapPrevKey(dek2, ch2.find(e => e.version === 2).wrappedPrev);
  const d0 = cc.unwrapPrevKey(d1, ch2.find(e => e.version === 1).wrappedPrev);
  t("la cadena baja dos versiones", d0.equals(dek0));

  // --- el último que sale borra el grupo ---
  const last = await api("POST", `/vaults/${vid}/leave`, a.tok);
  t("el último en salir borra el grupo", last.data.vaultDeleted === true && (await api("GET", "/vaults", a.tok)).data.vaults.length === 0);

  // --- borrar la cuenta equivale a salir: el grupo pide rotar ---
  const g2 = (await api("POST", "/vaults", a.tok, { json: { name: "G2" } })).data; const q2 = "?vaultId=" + g2.vaultId;
  await api("POST", "/pair/accept", x.tok, { json: { code: g2.inviteCode } });
  const g2dek = cc.newDEK();
  await api("POST", "/vault/keys" + q2, a.tok, { json: { forUserId: a.id, wrappedDek: cc.seal(g2dek, a.keys.publicKeyB64) } });
  const subir = (u, txt) => api("POST", "/vault/items" + q2, u.tok, { raw: cc.encryptPhoto(g2dek, Buffer.from(txt)), headers: { "X-Key-Version": "0" } });
  const deA = (await subir(a, "de-ana")).data.itemId, deX = (await subir(x, "de-xavi")).data.itemId;
  await api("POST", "/auth/delete-account", x.tok);
  V = (await api("GET", "/vault" + q2, a.tok)).data;
  t("borrar la cuenta cuenta como salir", V.vault.rekeyNeeded === true && V.events[0].kind === "left" && V.members.length === 1);

  t("borrar la cuenta borra sus fotos y deja las demás", !V.items.some(i => i.id === deX) && V.items.some(i => i.id === deA));

  // --- salir eligiendo: borrar o dejar mis fotos ---
  for (const borrar of [true, false]) {
    const g3 = (await api("POST", "/vaults", a.tok, { json: { name: "G3" } })).data; const q3 = "?vaultId=" + g3.vaultId;
    await api("POST", "/pair/accept", c.tok, { json: { code: g3.inviteCode } });
    const mia = (await api("POST", "/vault/items" + q3, c.tok, { raw: Buffer.from("cifrado") })).data.itemId;
    const suya = (await api("POST", "/vault/items" + q3, a.tok, { raw: Buffer.from("cifrado") })).data.itemId;
    const s3 = await api("POST", `/vaults/${g3.vaultId}/leave`, c.tok, { json: { deletePhotos: borrar } });
    const I = (await api("GET", "/vault" + q3, a.tok)).data.items;
    t(borrar ? "salir borrando quita mis fotos" : "salir dejándolas las conserva",
      s3.status === 200 && I.some(i => i.id === mia) === !borrar && I.some(i => i.id === suya));
  }

  // Vector de la cadena publicado en docs/E2EE-SPEC.md (lo usan también los tests de Android).
  t("vector de la cadena de claves", cc.unwrapPrevKey(Buffer.from("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff", "hex"),
    "AAAAAAAAAAAAAAAAhQMHwLJqsZ49NxOD2yiIbjQc72Jjt3qJ5jDcei/a4qnt3TEJPOC9UUfFEu+h2qLJ").toString("hex") ===
    "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100");

  console.log(`\nMIEMBROS OK (${ok})`);
} catch (e) { console.error("FALLO:", e.stack || e.message); process.exitCode = 1; }
finally { srv.close(); fs.rmSync(tmp, { recursive: true, force: true }); }
