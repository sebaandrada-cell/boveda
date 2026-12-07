// lang.js — Idioma de los correos: "es" o "en".
// Orden: campo `lang` del cuerpo (lo manda la app o la web) > cabecera Accept-Language > "es".
export function pickLang(req) {
  const body = req && req.body && typeof req.body.lang === "string" ? req.body.lang.trim().toLowerCase() : "";
  if (body.startsWith("en")) return "en";
  if (body.startsWith("es")) return "es";
  const h = String((req && req.headers && req.headers["accept-language"]) || "").trim().toLowerCase();
  if (h.startsWith("en")) return "en";
  return "es";
}
