import { codeFor } from "./codes.mjs";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),"names-"));
process.env.DB_PATH=path.join(tmp,"t.db"); process.env.BLOB_DIR=path.join(tmp,"b");
process.env.MASTER_KEY="44".repeat(32); process.env.JWT_SECRET="s"; process.env.NODE_ENV="test";
const {app}=await import("../src/server.js"); const srv=app.listen(0); await new Promise(r=>srv.once("listening",r));
const base=`http://127.0.0.1:${srv.address().port}`;
async function api(m,p,tok,json){const h={};if(tok)h.Authorization="Bearer "+tok;let b;if(json!==undefined){h["Content-Type"]="application/json";b=JSON.stringify(json);}const r=await fetch(base+p,{method:m,headers:h,body:b});return{status:r.status,data:await r.json()};}
let ok=0;const t=(n,c)=>{if(!c)throw new Error("FALLO: "+n);console.log("  ✓ "+n);ok++;};
async function mk(email,name){
  const reg=await api("POST","/auth/register",null,{email,password:"pass1234",birthDate:"1990-01-01",publicKey:"pk-"+email,...(name!==undefined?{name}:{})});
  const ver=await api("POST","/auth/verify",null,{email,code:await codeFor(email)});
  return {tok:ver.data.token,id:ver.data.userId};
}
try{
  const a=await mk("a@x.com","  Ana  ");
  const b=await mk("b@x.com");               // cuenta sin nombre (app vieja)
  const g=(await api("POST","/vaults",a.tok,{name:"G"})).data;
  const inv=(await api("GET","/vaults/"+g.vaultId+"/invite",a.tok)).data.inviteCode;
  await api("POST","/pair/accept",b.tok,{code:inv});
  let v=(await api("GET","/vault?vaultId="+g.vaultId,a.tok)).data;
  const nm=Object.fromEntries(v.memberNames.map(m=>[m.userId,m.name]));
  t("nombre guardado y recortado", nm[a.id]==="Ana");
  t("miembro sin nombre => null", nm[b.id]===null);
  t("members (ids) sigue igual para apps viejas", v.members.length===2 && v.members.includes(a.id));
  t("myName", v.myName==="Ana");
  const r=await api("POST","/me/name",b.tok,{name:"Beto"});
  t("POST /me/name ok", r.status===200);
  v=(await api("GET","/vault?vaultId="+g.vaultId,a.tok)).data;
  t("el otro ve el nombre nuevo", v.memberNames.find(m=>m.userId===b.id).name==="Beto");
  t("nombre vacío rechazado", (await api("POST","/me/name",b.tok,{name:"   "})).status===400);
  await api("POST","/me/name",b.tok,{name:"x".repeat(200)});
  v=(await api("GET","/vault?vaultId="+g.vaultId,a.tok)).data;
  t("nombre largo se recorta a 40", v.memberNames.find(m=>m.userId===b.id).name.length===40);
  t("/me/name exige sesión", (await api("POST","/me/name",null,{name:"z"})).status===401);
  console.log(`\nNAMES OK (${ok})`);
}catch(e){console.error("FALLO:",e.stack||e.message);process.exitCode=1;}finally{srv.close();fs.rmSync(tmp,{recursive:true,force:true});}
