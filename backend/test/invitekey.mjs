import { codeFor } from "./codes.mjs";
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),"invkey-"));
process.env.DB_PATH=path.join(tmp,"t.db"); process.env.BLOB_DIR=path.join(tmp,"b");
process.env.MASTER_KEY="44".repeat(32); process.env.JWT_SECRET="s"; process.env.NODE_ENV="test";
const {app}=await import("../src/server.js"); const srv=app.listen(0); await new Promise(r=>srv.once("listening",r));
const base=`http://127.0.0.1:${srv.address().port}`;
async function api(m,p,tok,json){const h={};if(tok)h.Authorization="Bearer "+tok;let b;if(json!==undefined){h["Content-Type"]="application/json";b=JSON.stringify(json);}const r=await fetch(base+p,{method:m,headers:h,body:b});return{status:r.status,data:await r.json()};}
let ok=0;const t=(n,c)=>{if(!c)throw new Error("FALLO: "+n);console.log("  ✓ "+n);ok++;};
async function mk(email){
  const reg=await api("POST","/auth/register",null,{email,password:"pass1234",birthDate:"1990-01-01",publicKey:"pk-"+email});
  const ver=await api("POST","/auth/verify",null,{email,code:await codeFor(email)});
  return {tok:ver.data.token,id:ver.data.userId};
}
try{
  const a=await mk("a@x.com"), b=await mk("b@x.com"), c=await mk("c@x.com");
  const g=(await api("POST","/vaults",a.tok,{name:"G"})).data;
  const vid=g.vaultId;
  await api("POST","/vault/keys?vaultId="+vid,a.tok,{forUserId:a.id,wrappedDek:"sealed-a"});
  const code=(await api("GET","/vaults/"+vid+"/invite",a.tok)).data;
  t("invite sin clave al principio", code.hasInviteKey===false);
  t("dice cuándo caduca (7 días)", Math.abs(code.expiresAt - Date.now() - 7*24*3600*1000) < 60000);

  let r=await api("GET","/pair/invite-key/"+code.inviteCode,b.tok);
  t("código viejo (sin blob) => inviteKey null", r.status===200 && r.data.inviteKey===null);
  t("código inexistente => 404", (await api("GET","/pair/invite-key/ZZZZZZZZ",b.tok)).status===404);
  t("exige sesión", (await api("GET","/pair/invite-key/"+code.inviteCode)).status===401);

  r=await api("POST","/vaults/"+vid+"/invite/key",c.tok,{code:code.inviteCode,wrappedKey:"blob-c"});
  t("un no-miembro no puede subir el blob", r.status===404);
  r=await api("POST","/vaults/"+vid+"/invite/key",a.tok,{code:"ZZZZZZZZ",wrappedKey:"blob"});
  t("código que no es del grupo => 404", r.status===404);
  r=await api("POST","/vaults/"+vid+"/invite/key",a.tok,{code:code.inviteCode,wrappedKey:"x".repeat(2000)});
  t("blob enorme rechazado", r.status===400);
  r=await api("POST","/vaults/"+vid+"/invite/key",a.tok,{code:code.inviteCode});
  t("sin blob => 400", r.status===400);
  r=await api("POST","/vaults/"+vid+"/invite/key",a.tok,{code:code.inviteCode,wrappedKey:"blob-1"});
  t("miembro sube el blob", r.status===200);
  r=await api("POST","/vaults/"+vid+"/invite/key",a.tok,{code:code.inviteCode,wrappedKey:"blob-2"});
  t("segunda subida no pisa la primera", r.status===200);

  t("hasInviteKey true", (await api("GET","/vaults/"+vid+"/invite",a.tok)).data.hasInviteKey===true);
  r=await api("GET","/pair/invite-key/"+code.inviteCode.toLowerCase(),b.tok);
  t("preview devuelve el blob (sin unirse)", r.data.inviteKey==="blob-1");
  t("preview NO une al grupo", (await api("GET","/vaults",b.tok)).data.vaults.length===0);

  r=await api("POST","/pair/accept",b.tok,{code:code.inviteCode});
  t("accept sigue funcionando igual", r.status===200 && r.data.vaultId===vid);
  r=await api("POST","/vault/keys?vaultId="+vid,b.tok,{forUserId:b.id,wrappedDek:"sealed-b"});
  t("el nuevo guarda su propia clave", r.status===200);
  r=await api("GET","/vault/key?vaultId="+vid,b.tok);
  t("y la recupera", r.data.wrappedDek==="sealed-b");

  // Código con prueba de entrada: sin ella no se entra aunque se sepa el código que ve el servidor.
  const crypto=await import("node:crypto");
  const proof=crypto.randomBytes(32), joinHash=crypto.createHash("sha256").update(proof).digest("base64");
  const g2=(await api("POST","/vaults",a.tok,{name:"G2"})).data, code2=g2.inviteCode;
  r=await api("POST","/vaults/"+g2.vaultId+"/invite/key",a.tok,{code:code2,wrappedKey:"blob",joinHash:"corto"});
  t("prueba mal formada => 400", r.status===400 && r.data.error==="bad_join_hash");
  r=await api("POST","/vaults/"+g2.vaultId+"/invite/key",a.tok,{code:code2,wrappedKey:"blob",joinHash});
  t("quien invita sube la prueba", r.status===200);
  await api("POST","/vaults/"+g2.vaultId+"/invite/key",a.tok,{code:code2,wrappedKey:"blob",joinHash:crypto.randomBytes(32).toString("base64")});
  r=await api("POST","/pair/accept",c.tok,{code:code2});
  t("sin prueba no se entra", r.status===403 && r.data.error==="proof_required");
  r=await api("POST","/pair/accept",c.tok,{code:code2,proof:crypto.randomBytes(32).toString("base64")});
  t("con otra prueba tampoco", r.status===403);
  t("y no quedó dentro", (await api("GET","/vaults",c.tok)).data.vaults.length===0);
  r=await api("POST","/pair/accept",c.tok,{code:code2,proof:proof.toString("base64")});
  t("con la prueba correcta entra (la segunda subida no la cambió)", r.status===200 && r.data.vaultId===g2.vaultId);

  // Anular un código que llevaba la clave deja el grupo pendiente de cambiarla, solo si la app lo pide.
  const rekey=async()=>(await api("GET","/vault/key?vaultId="+g2.vaultId,a.tok)).data.rekeyNeeded;
  r=await api("DELETE","/vaults/"+g2.vaultId+"/invite",a.tok);
  t("sin pedirlo (apps anteriores) no queda pendiente", r.data.revoked===1 && r.data.rekeyNeeded===false && await rekey()===false);
  await api("GET","/vaults/"+g2.vaultId+"/invite",a.tok);
  r=await api("DELETE","/vaults/"+g2.vaultId+"/invite?rotate=1",a.tok);
  t("un código sin clave tampoco la cambia", r.data.revoked===1 && r.data.rekeyNeeded===false && await rekey()===false);
  const code3=(await api("GET","/vaults/"+g2.vaultId+"/invite",a.tok)).data.inviteCode;
  await api("POST","/vaults/"+g2.vaultId+"/invite/key",a.tok,{code:code3,wrappedKey:"blob",joinHash});
  r=await api("DELETE","/vaults/"+g2.vaultId+"/invite?rotate=1",a.tok);
  t("un código con clave deja el cambio pendiente", r.data.rekeyNeeded===true && await rekey()===true);
  console.log(`\nINVITEKEY OK (${ok})`);
}catch(e){console.error("FALLO:",e.stack||e.message);process.exitCode=1;}finally{srv.close();fs.rmSync(tmp,{recursive:true,force:true});}
