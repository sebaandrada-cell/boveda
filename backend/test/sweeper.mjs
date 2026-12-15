// Barredor global de borrados diferidos (S4) y /admin/wipe-users fuera de producción (S5).
import { codeFor } from "./codes.mjs";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
import * as C from "../public/cryptoweb.js";
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),"sweep-"));
process.env.DB_PATH=path.join(tmp,"t.db"); process.env.BLOB_DIR=path.join(tmp,"b");
process.env.MASTER_KEY="44".repeat(32); process.env.JWT_SECRET="s"; process.env.NODE_ENV="test";
process.env.ADMIN_TOKEN="token-de-prueba-largo";
const {app,sweepAllExpiredItems}=await import("../src/server.js"); const {db}=await import("../src/db.js");
const srv=app.listen(0); await new Promise(r=>srv.once("listening",r));
const base=`http://127.0.0.1:${srv.address().port}`;
let tok;
async function api(m,p,{json,raw,headers={}}={}){const h={...headers};if(tok)h.Authorization="Bearer "+tok;let b;if(json!==undefined){h["Content-Type"]="application/json";b=JSON.stringify(json);}if(raw!==undefined){h["Content-Type"]="application/octet-stream";b=raw;}const r=await fetch(base+p,{method:m,headers:h,body:b});const ct=r.headers.get("content-type")||"";return{status:r.status,data:ct.includes("json")?await r.json():null};}
let ok=0;const t=(n,c)=>{if(!c)throw new Error("FALLO: "+n);console.log("  ✓ "+n);ok++;};
try{
  const kp=await C.generateKeypair();
  const reg=await api("POST","/auth/register",{json:{email:"s@x.com",password:"pass1234",birthDate:"1990-01-01",publicKey:kp.publicKeyB64}});
  tok=(await api("POST","/auth/verify",{json:{email:"s@x.com",code:await codeFor("s@x.com")}})).data.token;
  const g=(await api("POST","/vaults",{json:{name:"G"}})).data;
  const dek=C.newDEK();
  for (const txt of ["a","b"]) await api("POST","/vault/items?vaultId="+g.vaultId,{raw:await C.encryptPhoto(dek,new TextEncoder().encode(txt))});
  const items=(await api("GET","/vault?vaultId="+g.vaultId)).data.items;
  t("dos fotos subidas", items.length===2);
  const [a,b]=items;
  await api("DELETE",`/vault/items/${a.id}?vaultId=${g.vaultId}&graceSeconds=60`);
  const blobA=db.prepare("SELECT blob_path FROM items WHERE id = ?").get(a.id).blob_path;
  t("el blob existe durante la ventana de gracia", fs.existsSync(blobA));
  t("el barredor no toca lo que no ha vencido", sweepAllExpiredItems()===0);
  db.prepare("UPDATE items SET delete_at = ? WHERE id = ?").run(Date.now()-1000, a.id);
  // sin ninguna petición a /vault: solo el barredor
  t("el barredor borra la foto vencida", sweepAllExpiredItems()===1);
  t("fila borrada", !db.prepare("SELECT id FROM items WHERE id = ?").get(a.id));
  t("blob borrado del disco", !fs.existsSync(blobA));
  t("la otra foto sigue", !!db.prepare("SELECT id FROM items WHERE id = ?").get(b.id));

  const blobB=db.prepare("SELECT blob_path FROM items WHERE id = ?").get(b.id).blob_path;
  const H={headers:{"X-Admin-Token":"token-de-prueba-largo"}};
  process.env.NODE_ENV="production";
  const prod=await api("POST","/admin/wipe-users",H);
  process.env.NODE_ENV="test";
  t("/admin/wipe-users responde 404 en producción", prod.status===404);
  t("y no borra nada", db.prepare("SELECT COUNT(*) AS c FROM users").get().c===1);
  const dev=await api("POST","/admin/wipe-users",H);
  t("fuera de producción sigue funcionando", dev.status===200 && dev.data.deletedUsers===1);
  t("y ahora también borra los blobs del disco", !fs.existsSync(blobB));
  console.log(`\nSWEEPER OK (${ok})`);
}catch(e){console.error("FALLO:",e.stack||e.message);process.exitCode=1;}finally{srv.close();fs.rmSync(tmp,{recursive:true,force:true});}
