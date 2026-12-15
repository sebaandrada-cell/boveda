import { codeFor } from "./codes.mjs";
import fs from "node:fs"; import path from "node:path"; import os from "node:os"; import assert from "node:assert";
import * as C from "../public/cryptoweb.js";
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),"scope-"));
process.env.DB_PATH=path.join(tmp,"t.db"); process.env.BLOB_DIR=path.join(tmp,"b");
process.env.MASTER_KEY="33".repeat(32); process.env.JWT_SECRET="s"; process.env.NODE_ENV="test";
const {app}=await import("../src/server.js"); const srv=app.listen(0); await new Promise(r=>srv.once("listening",r));
const base=`http://127.0.0.1:${srv.address().port}`;
let tok;
async function api(m,p,{json,raw}={}){const h={};if(tok)h.Authorization="Bearer "+tok;let b;if(json!==undefined){h["Content-Type"]="application/json";b=JSON.stringify(json);}if(raw!==undefined){h["Content-Type"]="application/octet-stream";b=raw;}const r=await fetch(base+p,{method:m,headers:h,body:b});const ct=r.headers.get("content-type")||"";return{status:r.status,data:ct.includes("json")?await r.json():new Uint8Array(await r.arrayBuffer())};}
let ok=0;const t=(n,c)=>{if(!c)throw new Error("FALLO: "+n);console.log("  ✓ "+n);ok++;};
try{
  const kp=await C.generateKeypair();
  const reg=await api("POST","/auth/register",{json:{email:"u@x.com",password:"pass1234",birthDate:"1990-01-01",publicKey:kp.publicKeyB64}});
  const ver=await api("POST","/auth/verify",{json:{email:"u@x.com",code:await codeFor("u@x.com")}});
  tok=ver.data.token; const uid=ver.data.userId;
  // dos grupos, cada uno con su DEK
  const g1=(await api("POST","/vaults",{json:{name:"G1"}})).data;
  const dek1=C.newDEK(); await api("POST","/vault/keys?vaultId="+g1.vaultId,{json:{forUserId:uid,wrappedDek:await C.seal(dek1,kp.publicKeyB64)}});
  const g2=(await api("POST","/vaults",{json:{name:"G2"}})).data;
  const dek2=C.newDEK(); await api("POST","/vault/keys?vaultId="+g2.vaultId,{json:{forUserId:uid,wrappedDek:await C.seal(dek2,kp.publicKeyB64)}});
  t("usuario en 2 grupos", (await api("GET","/vaults")).data.vaults.length===2);
  // subir una foto al grupo 1 (con vaultId)
  await api("POST","/vault/items?vaultId="+g1.vaultId,{raw:await C.encryptPhoto(dek1,new TextEncoder().encode("foto-g1"))});
  const items1=(await api("GET","/vault?vaultId="+g1.vaultId)).data.items;
  const items2=(await api("GET","/vault?vaultId="+g2.vaultId)).data.items;
  t("la foto está en G1", items1.length===1);
  t("la foto NO aparece en G2 (scoping por vaultId)", items2.length===0);
  console.log(`\nSCOPING OK (${ok})`);
}catch(e){console.error("FALLO:",e.stack||e.message);process.exitCode=1;}finally{srv.close();fs.rmSync(tmp,{recursive:true,force:true});}
