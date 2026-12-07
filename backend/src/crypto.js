// crypto.js — Primitivas de cifrado simetrico (AES-256-GCM) y "crypto-shredding".
//
// El envoltorio de claves (envelope encryption) vive en kms.js. Aca quedan solo las
// primitivas: cifrar/descifrar datos con una clave dada.
//
// Modelo de datos:
//   - DEK (Data Encryption Key): clave AES-256 por boveda que cifra cada foto. Vive envuelta.
//   - KEK (Key Encryption Key): clave que envuelve la DEK; gestionada por el KMS (ver kms.js).
//
// Crypto-shredding: borrar de forma irreversible = DESTRUIR la DEK envuelta. Aunque
// sobrevivieran blobs cifrados en un backup, sin la DEK son ilegibles.

import crypto from "node:crypto";

const ALG = "aes-256-gcm";

// Cifra datos arbitrarios con una clave dada. Formato: [iv(12) | tag(16) | ciphertext].
export function encrypt(key, plaintext) {
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv(ALG, key, iv);
  const ct = Buffer.concat([cipher.update(plaintext), cipher.final()]);
  const tag = cipher.getAuthTag();
  return Buffer.concat([iv, tag, ct]);
}

export function decrypt(key, blob) {
  const iv = blob.subarray(0, 12);
  const tag = blob.subarray(12, 28);
  const ct = blob.subarray(28);
  const decipher = crypto.createDecipheriv(ALG, key, iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(ct), decipher.final()]);
}

export function randomId(bytes = 16) {
  return crypto.randomBytes(bytes).toString("hex");
}
