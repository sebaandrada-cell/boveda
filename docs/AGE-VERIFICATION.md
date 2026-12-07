# Verificación de edad

Manejar contenido íntimo de adultos hace que la verificación de edad sea un requisito legal de primer día, no un agregado. Esto define un enfoque por niveles.

## Nivel actual (implementado): fecha de nacimiento

El registro pide **fecha de nacimiento** y el servidor calcula la edad y **rechaza a menores de 18** (`/auth/register` → `403 underage`). Se guarda `age_verified` y `age_method = 'self_dob'`.

Es auto-declarado: disuade y deja registro de la afirmación del usuario, pero no prueba la identidad. Suficiente para desarrollo y pruebas; **no** para producción en mercados con exigencias estrictas.

## Nivel producción: verificación con proveedor de identidad

Para producción se integra un proveedor de verificación de edad/identidad (KYC). Opciones habituales: **Stripe Identity**, **Veriff**, **Onfido**, **Yoti** (incluye estimación de edad por selfie), **Persona**.

Flujo recomendado (sin que la app maneje documentos sensibles):

1. El cliente pide al backend una sesión de verificación; el backend la crea contra el proveedor y devuelve un token/URL.
2. El usuario completa la verificación dentro del SDK/web del proveedor (documento + selfie, o estimación de edad).
3. El proveedor notifica el resultado al backend por **webhook** firmado.
4. El backend marca `age_verified = 1`, `age_method = 'provider:<nombre>'`, y guarda **solo** el resultado (mayor/menor de 18) y un id de verificación — **no** el documento ni la imagen.
5. Sin verificación aprobada, la cuenta no puede crear ni acceder a bóvedas.

### Principios

- **Minimización de datos:** guardar el veredicto, no los datos biométricos ni el documento. Que el proveedor sea el custodio.
- **Privacidad:** preferir métodos de *estimación de edad* cuando el riesgo lo permita (menos datos que un documento).
- **Reverificación:** poder re-pedir verificación ante señales de riesgo.
- **Cumplimiento por mercado:** las exigencias varían por país (p. ej. normas de verificación de edad para contenido adulto). Requiere asesoría legal local antes del lanzamiento.

## Recomendación de implementación por fases

1. **Hoy (dev/beta cerrada):** DOB autodeclarada (implementado). Aceptable solo para pruebas con usuarios conocidos.
2. **Antes del lanzamiento público:** integrar un proveedor KYC con *estimación de edad por selfie* como mínimo (menos datos que documento), gating duro: sin veredicto aprobado no se crean ni acceden bóvedas. Guardar solo veredicto + id de verificación.
3. **Mercados estrictos:** verificación por documento + liveness donde la ley lo exija (varios estados de EE.UU. y la tendencia EU/UK de *age assurance* para contenido adulto). Decidir por mercado con asesoría legal local (ver `docs/LEGAL.md`).

El gating debe vivir en el backend (no confiar en el cliente): el endpoint que crea/abre bóvedas debe rechazar si `age_verified != 1` con el método exigido por el mercado del usuario.

## Dónde se conecta en el código

- `backend/src/server.js` → `/auth/register` (cálculo de edad por DOB; punto donde se exigiría el veredicto del proveedor) y los endpoints `/vaults`, `/pair/accept` (donde aplicar el gating duro).
- Columnas `users.age_verified` y `users.age_method` ya previstas en `backend/src/db.js`.
- Revisión legal y obligaciones asociadas: `docs/LEGAL.md`.
