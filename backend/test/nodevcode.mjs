// Issue #5: en producción el código de verificación/recuperación nunca vuelve en la respuesta HTTP,
// ni siquiera si el correo falla; y sin SMTP_HOST el servidor no arranca.
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
import { spawnSync } from "node:child_process"; import { fileURLToPath } from "node:url";
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),"nodevcode-"));
let ok=0;const t=(n,c)=>{if(!c)throw new Error("FALLO: "+n);console.log("  ✓ "+n);ok++;};
const serverJs=path.join(path.dirname(fileURLToPath(import.meta.url)),"../src/server.js");
// 1) Producción sin SMTP_HOST: no arranca.
const env={...process.env,NODE_ENV:"production",MASTER_KEY:"66".repeat(32),JWT_SECRET:"secreto-de-prueba-largo",
  DB_PATH:path.join(tmp,"a.db"),BLOB_DIR:path.join(tmp,"a"),PORT:"0",HOST:"127.0.0.1"};
delete env.SMTP_HOST;
const r=spawnSync(process.execPath,["--experimental-sqlite",serverJs],{env,encoding:"utf8",timeout:15000});
t("sin SMTP_HOST en producción el servidor sale con error", r.status===1 && /SMTP_HOST/.test(r.stderr));
// 2) Producción con SMTP que falla (puerto cerrado): ningún endpoint devuelve el código.
process.env.DB_PATH=path.join(tmp,"t.db"); process.env.BLOB_DIR=path.join(tmp,"b");
process.env.MASTER_KEY="66".repeat(32); process.env.JWT_SECRET="secreto-de-prueba-largo";
process.env.NODE_ENV="production"; process.env.SMTP_HOST="127.0.0.1"; process.env.SMTP_PORT="9";
const {app}=await import("../src/server.js");
const srv=app.listen(0); await new Promise(r=>srv.once("listening",r));
const base=`http://127.0.0.1:${srv.address().port}`;
const post=async(p,json)=>{const r=await fetch(base+p,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(json)});return{status:r.status,text:await r.text()};};
const sinCodigo=(x)=>!/devCode/.test(x.text) && !/\b\d{6}\b/.test(x.text);
try{
  const reg=await post("/auth/register",{email:"v@x.com",password:"pass1234",birthDate:"1990-01-01",publicKey:"A".repeat(44)});
  t("register responde sin código", reg.status===200 && sinCodigo(reg));
  const res=await post("/auth/resend",{email:"v@x.com"});
  t("resend responde sin código", res.status===200 && sinCodigo(res));
  const rr=await post("/auth/password/reset-request",{email:"v@x.com"});
  t("reset-request responde sin código", rr.status===200 && sinCodigo(rr));
  console.log(`\nNO DEVCODE OK (${ok})`);
}catch(e){console.error("FALLO:",e.stack||e.message);process.exitCode=1;}
finally{srv.close();fs.rmSync(tmp,{recursive:true,force:true});setTimeout(()=>process.exit(),50);}
