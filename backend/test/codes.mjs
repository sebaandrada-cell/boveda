// codes.mjs — Lee el código de verificación de un usuario directamente de la base de datos.
// El servidor ya no devuelve el código en la respuesta HTTP (issue #5), así que los tests lo sacan de aquí.
// Importar solo después de fijar DB_PATH: usa la misma instancia de db.js que server.js.
export async function codeFor(email) {
  const { db } = await import("../src/db.js");
  return db.prepare("SELECT verify_code FROM users WHERE email = ?").get(email)?.verify_code;
}
