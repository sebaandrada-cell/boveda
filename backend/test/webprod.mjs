// En producción no se sirve el cliente web (S6): solo las páginas legales; la raíz redirige.
import fs from "node:fs"; import path from "node:path"; import os from "node:os";
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),"webprod-"));
process.env.DB_PATH=path.join(tmp,"t.db"); process.env.BLOB_DIR=path.join(tmp,"b");
process.env.MASTER_KEY="55".repeat(32); process.env.JWT_SECRET="secreto-de-prueba-largo";
process.env.NODE_ENV="production"; process.env.SMTP_HOST="127.0.0.1"; process.env.SMTP_PORT="9"; process.env.HOST="127.0.0.1"; process.env.PORT="0";
const {app}=await import("../src/server.js");
const srv=app.listen(0); await new Promise(r=>srv.once("listening",r));
const base=`http://127.0.0.1:${srv.address().port}`;
const get=(p)=>fetch(base+p,{redirect:"manual"});
let ok=0;const t=(n,c)=>{if(!c)throw new Error("FALLO: "+n);console.log("  ✓ "+n);ok++;};
try{
  const root=await get("/");
  t("la raíz redirige a la web pública", root.status===302 && /boveda-web/.test(root.headers.get("location")||""));
  for (const p of ["/index.html","/cryptoweb.js","/bip39-en.js"]) t(`${p} no se sirve`, (await get(p)).status===404);
  for (const p of ["/privacidad","/privacy","/terminos","/terms","/cookies","/cookies-en"]) t(`${p} sigue disponible`, (await get(p)).status===200);
  t("la API sigue respondiendo", (await get("/health")).status===200);
  console.log(`\nWEB PROD OK (${ok})`);
}catch(e){console.error("FALLO:",e.stack||e.message);process.exitCode=1;}
finally{srv.close();fs.rmSync(tmp,{recursive:true,force:true});setTimeout(()=>process.exit(),50);}
