# Check de punta a punta — BÃ³veda

Estado revisado del sistema completo. La **web es solo para testing interno**; lo que sale al público son las **apps móviles (iOS/Android)**.

## Resultado de pruebas automáticas (`cd backend && npm test`)

| Suite | Qué cubre | Resultado |
|-------|-----------|-----------|
| `e2e.mjs` | Flujo completo backend con cripto real de 2–3 clientes: registro+verificación email, login, edad 18+, grupos, reparto de claves, subir/ver E2EE, borrado (foto con gracia, todas, grupo), aviso de captura, recuperación | **51 ✓** |
| `webcrypto.mjs` | Cripto del cliente web vs vectores + interoperabilidad con la referencia | **8 ✓** |
| `webflow.mjs` | Dos clientes web reales contra el server en vivo (registro→verify→grupo→foto→borrado→login otro dispositivo) | **12 ✓** |
| `scoping.mjs` | Aislamiento entre grupos (las fotos de un grupo no aparecen en otro) | **3 ✓** |
| `sso.mjs` | Verificación de ID tokens Google/Apple (firma, iss, aud, exp) | **6 ✓** |

**Total: 80 verificaciones en verde.**

## Inventario de endpoints del backend

Auth: `POST /auth/register` · `POST /auth/verify` · `POST /auth/resend` · `POST /auth/login` · `POST /auth/sso` · `POST /auth/refresh` · `POST /auth/logout` · `POST|GET /auth/recovery` · `POST /auth/public-key`

Grupos: `POST /vaults` · `GET /vaults` · `GET /vaults/:id/invite` · `POST /pair/accept`

Bóveda/E2EE: `GET /vault` · `POST /vault/keys` · `GET /vault/key` · `GET /vault/members`

Fotos: `POST /vault/items` (ciphertext) · `POST /vault/items/:id/confirm` · `GET /vault/items/:id/content` (ciphertext)

Borrado (todo unilateral, gracia 60s, cancelable por quien inició): `DELETE /vault/items/:id` (+ `/delete/cancel`) · `POST /vault/clear` (+ `/clear/cancel`) · `POST /vault/destroy` (+ `/destroy/cancel`)

Seguridad: `POST /vault/screenshot` (aviso al grupo) · `GET /health`

## Propiedades de seguridad verificadas

- **E2EE real:** el servidor solo almacena ciphertext y claves envueltas; nunca puede descifrar (verificado en e2e y webcrypto).
- **Las fotos NO se guardan en ningún lado fuera del servidor cifrado.** Revisión de código: no hay llamadas a galería/disco (`UIImageWriteToSavedPhotosAlbum`, `MediaStore`, etc.) en iOS ni Android. La cámara captura → cifra → sube; el visor descifra en memoria y no ofrece guardar.
- **Capturas de pantalla:**
  - **Android:** bloqueadas de verdad (FLAG_SECURE) — no se puede capturar.
  - **iOS:** Apple no permite bloquearlas; la app las **detecta y avisa a TODO el grupo** ("alguien intentó hacer una captura"). Verificado en e2e (`/vault/screenshot` → aparece en `alerts`).
  - **Web (testing):** muestra los avisos de otros; no puede detectar capturas (limitación del navegador).
- **Borrado irrecuperable:** al destruir un grupo se eliminan blobs + claves envueltas (crypto-shredding); contenido matemáticamente irrecuperable.
- **Auth:** JWT con expiración + refresh con rotación; contraseñas con scrypt; verificación de email; SSO Google/Apple con validación de firma; biometría local (Face/Touch/huella) para reabrir.

## Estado por cliente

| Cliente | Estado |
|---------|--------|
| Backend | ✅ Funcional y probado (80 checks). Listo para desplegar con HTTPS. |
| Web (testing) | ✅ Funcional: flujo completo. Solo para pruebas internas. |
| iOS | 🟡 Código fuente completo. Falta: generar proyecto Xcode, configurar SSO (Apple/Google) y compilar/firmar (requiere Apple Developer). |
| Android | 🟡 Código fuente completo. Falta: abrir en Android Studio, configurar SSO Google y compilar el APK. |

Ver `docs/BUILD.md` para generar los instaladores.
