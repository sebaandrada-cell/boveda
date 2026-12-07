// store.js — Almacenamiento de objetos (blobs cifrados) en disco.
// En produccion se reemplaza por S3 / Cloud Storage manteniendo la misma interfaz.
// Importante: aqui SOLO se guardan bytes ya cifrados. El servidor de archivos nunca ve el plano.

import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const BLOB_DIR = process.env.BLOB_DIR || path.join(__dirname, "..", "data", "blobs");
fs.mkdirSync(BLOB_DIR, { recursive: true });

export function putBlob(id, encryptedBuffer) {
  const p = path.join(BLOB_DIR, id + ".bin");
  fs.writeFileSync(p, encryptedBuffer);
  return p;
}

export function getBlob(blobPath) {
  return fs.readFileSync(blobPath);
}

export function deleteBlob(blobPath) {
  try { fs.unlinkSync(blobPath); } catch { /* ya no existe */ }
}
