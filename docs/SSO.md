# SSO con Google y Apple (+ cómo convive con el E2EE)

La app permite registrarse/loguearse con **Google** o **Apple**, pidiendo el **mínimo**: solo el email. El backend valida el ID token del proveedor y crea/loguea al usuario por su email (ya verificado por Google/Apple).

## Cómo funciona

1. La app móvil muestra el botón "Continuar con Google/Apple". El usuario autentica con el proveedor (que ya maneja su propia MFA/biometría).
2. El proveedor devuelve un **ID token** (un JWT firmado).
3. La app lo manda a `POST /auth/sso { provider, idToken, birthDate?, publicKey }`.
4. El backend valida la firma del token contra las claves públicas del proveedor (JWKS), y el `iss`/`aud`/`exp`. Si es válido, crea o loguea al usuario por email y emite los tokens de la app.
5. Para un usuario **nuevo**, como Google/Apple con scope mínimo no dan la fecha de nacimiento, la app pide la **fecha de nacimiento** (18+) una vez y la manda en el mismo request.

El backend nunca recibe la contraseña de Google/Apple; solo un token firmado que puede verificar.

## Setup (lo que tenés que hacer vos)

### Google
1. Google Cloud Console → crear proyecto → "APIs y servicios" → "Credenciales".
2. Crear **OAuth Client ID** para iOS y otro para Android (con el bundle id / package name y el SHA-1 de la app en Android).
3. El `aud` de los tokens será ese client ID. Configurá en el backend:
   ```
   GOOGLE_CLIENT_ID=xxxxxxxx.apps.googleusercontent.com
   ```
   (Si usás client IDs distintos por plataforma, se puede ampliar para aceptar varios.)

### Apple
1. Apple Developer (USD 99/año) → Identifiers → habilitar **Sign in with Apple** en el App ID.
2. Crear un **Services ID** (será el `aud`).
3. Configurá:
   ```
   APPLE_CLIENT_ID=com.tudominio.appparejas
   ```
> Apple **exige** ofrecer "Sign in with Apple" si ofrecés otros SSO de terceros (como Google) en iOS.

Reiniciá el backend tras configurar. Sin estas variables, `/auth/sso` responde `sso_not_configured` y el SSO queda deshabilitado (el login con email/contraseña sigue andando).

## SSO + E2EE (importante)

Con SSO no hay contraseña, así que la **portabilidad de la clave de cifrado entre dispositivos** se hace con la **frase de recuperación** (igual que ya existe):

- Primer login con SSO en un dispositivo → la app genera el par de claves, sube la pública y te muestra la **frase de recuperación** para guardar.
- En un dispositivo **nuevo** con el mismo SSO → la app detecta que la clave local no coincide y te pide la **frase** para restaurar el acceso a las fotos.

Es decir: **SSO resuelve la identidad/login; la frase de recuperación resuelve el cifrado E2EE.** El servidor nunca puede descifrar en ningún caso.

## Biometría (Face ID / Touch ID / huella)

La biometría **no reemplaza** al SSO: es un candado **local** que protege abrir la app y usar la clave privada guardada en el dispositivo. Flujo "seguro pero no molesto":

- Te logueás una vez con SSO (que ya trae la MFA del proveedor).
- Después, cada vez que abrís la app, se desbloquea con **Face ID/Touch ID** (iOS) o **huella/cara** (Android) — sin volver a poner contraseña.

Ver la implementación nativa en `ios/` y `android/`.

## Endpoint

`POST /auth/sso`
```json
{ "provider": "google" | "apple", "idToken": "<jwt del proveedor>", "birthDate": "YYYY-MM-DD", "publicKey": "<x25519 base64>" }
```
Respuestas: `200` con tokens; `400 birth_date_required` (usuario nuevo sin DOB); `403 underage`; `401 invalid_sso_token`; `400 sso_not_configured`.
