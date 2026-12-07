// webcrypto.mjs — Valida el cripto del cliente web (public/cryptoweb.js) contra los vectores
// del spec y comprueba INTEROPERABILIDAD con la implementación de referencia (Node).
// Correr:  node test/webcrypto.mjs

import * as web from "../public/cryptoweb.js";
import * as ref from "../reference/clientcrypto.mjs";

const hex = h => Uint8Array.from(h.match(/../g).map(x => parseInt(x, 16)));
let ok = 0;
const t = (n, c) => { if (!c) throw new Error("FALLO: " + n); console.log("  ✓ " + n); ok++; };

console.log("Cripto del cliente WEB\n");

// 1) Vector de foto del spec
const dek = hex("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff");
const blob = hex("000000000000000000000000a6595d1c67f64219a7b1455721d62452ad9d46c1f579866cfe");
t("web descifra el vector de foto del spec", new TextDecoder().decode(await web.decryptPhoto(dek, blob)) === "foto-demo");

// 2) Roundtrip de foto
const photo = new TextEncoder().encode("foto íntima de prueba");
t("roundtrip de foto", new TextDecoder().decode(await web.decryptPhoto(dek, await web.encryptPhoto(dek, photo))) === "foto íntima de prueba");

// 3) Interop sellado: WEB -> REFERENCIA
const refKp = ref.generateKeypair();
const sealedWeb = await web.seal(dek, refKp.publicKeyB64);
t("sellado en WEB se abre en la REFERENCIA (Node)", Buffer.from(ref.open(sealedWeb, refKp.privateKey, refKp.publicKeyB64)).equals(Buffer.from(dek)));

// 4) Interop sellado: REFERENCIA -> WEB
const webKp = await web.generateKeypair();
const sealedRef = ref.seal(Buffer.from(dek), webKp.publicKeyB64);
t("sellado en la REFERENCIA se abre en WEB", Buffer.from(await web.open(sealedRef, webKp.privateJwk, webKp.publicKeyB64)).equals(Buffer.from(dek)));

// 5) Recuperación roundtrip
const secret = web.newRecoverySecret();
const privRaw = web.privRawFromJwk(webKp.privateJwk);
const back = await web.unwrapPrivateKey(await web.wrapPrivateKey(privRaw, secret), secret);
t("recuperación: unwrap == clave privada", Buffer.from(back).equals(Buffer.from(privRaw)));

// 6) BIP39
const phrase = await web.secretToMnemonic(secret);
t("BIP39: 12 palabras", phrase.split(" ").length === 12);
t("BIP39: roundtrip del secreto", Buffer.from(await web.mnemonicToSecret(phrase)).equals(Buffer.from(secret)));
// Frase fija con checksum inválido («abandon» x12; la válida acaba en «about»). Antes se cambiaba la
// última palabra por «zoo» y 1 de cada 16 veces el checksum cuadraba por casualidad.
let bad = false; try { await web.mnemonicToSecret(Array(12).fill("abandon").join(" ")); } catch { bad = true; }
t("BIP39: frase con checksum inválido rechazada", bad);

console.log(`\nWEB CRYPTO OK (${ok})`);
