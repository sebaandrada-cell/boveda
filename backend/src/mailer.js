// mailer.js — Envío del código de verificación por email.
// Configurá SMTP por variables de entorno (ver docs/EMAIL.md). Si no hay SMTP configurado,
// el código se imprime en la consola del servidor (modo desarrollo) para poder probar.

import nodemailer from "nodemailer";

let _t;
function transporter() {
  if (_t !== undefined) return _t;
  if (!process.env.SMTP_HOST) { _t = null; return null; }
  _t = nodemailer.createTransport({
    host: process.env.SMTP_HOST,
    port: Number(process.env.SMTP_PORT || 587),
    secure: process.env.SMTP_SECURE === "true",   // true para 465
    auth: process.env.SMTP_USER ? { user: process.env.SMTP_USER, pass: process.env.SMTP_PASS } : undefined,
  });
  return _t;
}

export function smtpConfigured() { return !!process.env.SMTP_HOST; }

// Nombre de la app por idioma: «Bóveda» en español y «Our Vault» en inglés.
export const BRAND = { es: "Bóveda", en: "Our Vault" };

// Un texto por motivo: quien recibe un código que no pidió tiene que saber para qué sirve.
const CODES = {
  verify: {
    es: ["Tu código de verificación", "Tu código para verificar el correo es:", "Si no has creado una cuenta, ignora este mensaje."],
    en: ["Your verification code", "Your code to verify your email is:", "If you did not create an account, please ignore this message."],
  },
  reset: {
    es: ["Cambiar tu contraseña", "Tu código para cambiar la contraseña es:", "Si no lo has pedido tú, no hagas nada: tu contraseña sigue igual. No le des este código a nadie."],
    en: ["Change your password", "Your code to change your password is:", "If you did not ask for this, do nothing: your password stays the same. Do not share this code with anyone."],
  },
  delete: {
    es: ["Borrar tu cuenta", "Tu código para BORRAR tu cuenta es:", "Al usarlo se borran para siempre tu cuenta y las fotos que subiste. Si no lo has pedido tú, no hagas nada y no le des este código a nadie."],
    en: ["Delete your account", "Your code to DELETE your account is:", "Using it permanently deletes your account and the photos you uploaded. If you did not ask for this, do nothing and do not share this code with anyone."],
  },
};
const langOf = (lang) => (lang === "en" ? "en" : "es");

export function codeMessage(kind, code, lang = "es") {
  const l = langOf(lang), [subject, intro, note] = CODES[kind][l];
  const ttl = l === "en" ? "It expires in 15 minutes." : "Vence en 15 minutos.";
  return { subject: `${subject} — ${BRAND[l]}`, text: `${intro} ${code}\n\n${ttl} ${note}` };
}

// Alguien intentó registrarse con un correo que ya tiene cuenta. Solo lo sabe el dueño del buzón.
export function accountExistsMessage(lang = "es") {
  return langOf(lang) === "en"
    ? { subject: `You already have an account — ${BRAND.en}`,
        text: "Someone tried to create an account with this email, but you already have one.\n\nIf it was you, go back and sign in. If you don't remember your password, use “Forgot my password”. If it wasn't you, there is nothing to do: your account has not changed." }
    : { subject: `Ya tienes una cuenta — ${BRAND.es}`,
        text: "Alguien ha intentado crear una cuenta con este correo, pero ya tienes una.\n\nSi has sido tú, vuelve atrás e inicia sesión. Si no recuerdas la contraseña, usa «Olvidé mi contraseña». Si no has sido tú, no hace falta que hagas nada: tu cuenta no ha cambiado." };
}

// Dos registros del mismo correo con contraseñas distintas: el pendiente se anula y hay que esperar.
export function signupCancelledMessage(lang = "es") {
  return langOf(lang) === "en"
    ? { subject: `Your sign-up was cancelled — ${BRAND.en}`,
        text: "Someone tried to sign up with this email using two different passwords. We can't tell which one is yours, so we cancelled the sign-up and any earlier code no longer works.\n\nIf you were creating an account, wait 15 minutes, sign up again and use the new code. If it wasn't you, there is nothing to do." }
    : { subject: `Se anuló el registro — ${BRAND.es}`,
        text: "Alguien ha intentado registrarse con este correo usando dos contraseñas distintas. No podemos saber cuál es la tuya, así que hemos anulado el registro y los códigos anteriores ya no sirven.\n\nSi estabas creando una cuenta, espera 15 minutos, regístrate otra vez y usa el código nuevo. Si no has sido tú, no hace falta que hagas nada." };
}

export const sendCode = (kind, email, code, lang) =>
  send(email, codeMessage(kind, code, lang), lang, `código (${kind}): ${code}`);
export const sendAccountExists = (email, lang) =>
  send(email, accountExistsMessage(lang), lang, "aviso de cuenta existente");
export const sendSignupCancelled = (email, lang) =>
  send(email, signupCancelledMessage(lang), lang, "aviso de registro anulado");

// Aviso de denuncia para quien lleva Bóveda (REPORT_EMAIL o, si no está, la cuenta que envía los correos).
// Lleva identificadores, no correos: los datos de las cuentas se miran con src/moderate.js.
export function sendReport(r) {
  const to = process.env.REPORT_EMAIL || process.env.SMTP_USER || "consola";
  const text = [`Denuncia ${r.id}`, `Motivo: ${r.reason}`, `Denunciado: ${r.target}`, `Denuncia: ${r.reporter}`,
    `Grupo: ${r.vaultId}`, `Foto: ${r.itemId || "(se denuncia a la persona)"}`, "", r.details || "(sin comentario)"].join("\n");
  return send(to, { subject: `Denuncia (${r.reason}) — ${BRAND.es}`, text }, "es", `denuncia ${r.id}`);
}

async function send(email, { subject, text }, lang, devNote) {
  const t = transporter();
  if (!t) {
    console.log(`\n📧 [DEV] Para ${email}, ${devNote}  (configura SMTP para enviarlo por email)\n`);
    return;
  }
  // Un fallo de SMTP (DNS, auth, timeout) lo recoge quien llama; no tumba el servidor.
  await t.sendMail({
    from: process.env.SMTP_FROM || `${BRAND[langOf(lang)]} <no-reply@appparejas.local>`,
    to: email, subject, text,
  });
}
