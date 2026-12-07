// Prueba del idioma de los correos: pickLang y verificationMessage.
import assert from "node:assert/strict";
import { pickLang } from "../src/lang.js";
import { verificationMessage, BRAND } from "../src/mailer.js";

const r = (body, al) => ({ body, headers: al ? { "accept-language": al } : {} });
assert.equal(pickLang(r({ lang: "en" })), "en");
assert.equal(pickLang(r({ lang: "EN-GB" })), "en");
assert.equal(pickLang(r({ lang: "es" }, "en-US,en;q=0.9")), "es");   // el campo explícito manda
assert.equal(pickLang(r({}, "en-US,en;q=0.9")), "en");
assert.equal(pickLang(r({}, "es-ES,es;q=0.9,en;q=0.8")), "es");
assert.equal(pickLang(r({ lang: 5 })), "es");
assert.equal(pickLang(r(undefined)), "es");
assert.equal(pickLang({}), "es");

const es = verificationMessage("123456", "es");
assert.match(es.subject, /Bóveda/); assert.match(es.text, /123456/); assert.match(es.text, /Vence en 15 minutos/);
const en = verificationMessage("123456", "en");
assert.match(en.subject, /Our Vault/); assert.match(en.text, /123456/); assert.match(en.text, /expires in 15 minutes/);
assert.equal(BRAND.es, "Bóveda"); assert.equal(BRAND.en, "Our Vault");
console.log("lang OK");
