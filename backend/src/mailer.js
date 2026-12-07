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

export function verificationMessage(code, lang = "es") {
  if (lang === "en") {
    return {
      subject: `Your verification code — ${BRAND.en}`,
      text: `Your verification code is: ${code}\n\nIt expires in 15 minutes. If you did not create an account, please ignore this message.`,
    };
  }
  return {
    subject: `Tu código de verificación — ${BRAND.es}`,
    text: `Tu código de verificación es: ${code}\n\nVence en 15 minutos. Si no creaste una cuenta, ignorá este mensaje.`,
  };
}

export async function sendVerificationCode(email, code, lang = "es") {
  const t = transporter();
  if (!t) {
    console.log(`\n📧 [DEV] Código de verificación para ${email}: ${code}  (configurá SMTP para enviarlo por email)\n`);
    return;
  }
  try {
    const l = lang === "en" ? "en" : "es";
    const { subject, text } = verificationMessage(code, l);
    await t.sendMail({
      from: process.env.SMTP_FROM || `${BRAND[l]} <no-reply@appparejas.local>`,
      to: email,
      subject,
      text,
    });
  } catch (e) {
    // Nunca dejar que un fallo de SMTP (DNS, auth, timeout) tire abajo el servidor.
    console.error(`✗ No se pudo enviar el email a ${email}: ${e.message}`);
    const err = new Error("email_send_failed");
    err.cause = e;
    throw err;
  }
}
