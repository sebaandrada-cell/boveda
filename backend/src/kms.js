// kms.js — Abstraccion de KMS con "envelope encryption".
//
// Patron: cada boveda tiene una DEK (Data Encryption Key, AES-256) que cifra las fotos.
// La DEK NO se guarda en claro: se "envuelve" (wrap) con una KEK (Key Encryption Key) que
// vive en el KMS. En la DB solo queda la DEK envuelta. Para usarla, el KMS la desenvuelve.
//
// Ventaja sobre tener la clave maestra en una env var: la KEK nunca sale del KMS/HSM,
// las operaciones quedan auditadas, y rotar la KEK no obliga a recifrar las fotos.
//
// Proveedores conmutables por env KMS_PROVIDER:
//   - "local" (default): KEK = MASTER_KEY (AES-256-GCM). Para desarrollo.
//   - "aws":   AWS KMS (Encrypt/Decrypt). Requiere @aws-sdk/client-kms y KMS_KEY_ID.

import crypto from "node:crypto";
import { encrypt, decrypt } from "./crypto.js";

// --- Proveedor LOCAL (desarrollo) ---
function localKEK() {
  const hex = process.env.MASTER_KEY;
  if (hex && hex.length === 64) return Buffer.from(hex, "hex");
  return crypto.createHash("sha256").update("dev-master-key-change-me").digest();
}

const localProvider = {
  name: "local",
  async wrap(dek) { return encrypt(localKEK(), dek).toString("base64"); },
  async unwrap(wrappedB64) { return decrypt(localKEK(), Buffer.from(wrappedB64, "base64")); },
};

// --- Proveedor AWS KMS (produccion) ---
// Se carga de forma perezosa para no exigir la dependencia en desarrollo.
function awsProvider() {
  let clientPromise;
  async function client() {
    if (!clientPromise) {
      const { KMSClient } = await import("@aws-sdk/client-kms"); // npm i @aws-sdk/client-kms
      clientPromise = Promise.resolve(new KMSClient({ region: process.env.AWS_REGION }));
    }
    return clientPromise;
  }
  return {
    name: "aws",
    async wrap(dek) {
      const { EncryptCommand } = await import("@aws-sdk/client-kms");
      const c = await client();
      const out = await c.send(new EncryptCommand({ KeyId: process.env.KMS_KEY_ID, Plaintext: dek }));
      return Buffer.from(out.CiphertextBlob).toString("base64");
    },
    async unwrap(wrappedB64) {
      const { DecryptCommand } = await import("@aws-sdk/client-kms");
      const c = await client();
      const out = await c.send(new DecryptCommand({ CiphertextBlob: Buffer.from(wrappedB64, "base64") }));
      return Buffer.from(out.Plaintext);
    },
  };
}

let _provider;
export function kms() {
  if (_provider) return _provider;
  _provider = (process.env.KMS_PROVIDER === "aws") ? awsProvider() : localProvider;
  return _provider;
}

// Genera una DEK nueva (AES-256) ya envuelta por el KMS.
export async function newWrappedDEK() {
  const dek = crypto.randomBytes(32);
  const wrapped = await kms().wrap(dek);
  dek.fill(0);
  return wrapped;
}

// Desenvuelve la DEK para usarla (el llamador debe limpiarla con .fill(0) al terminar).
export async function openDEK(wrappedB64) {
  return kms().unwrap(wrappedB64);
}
