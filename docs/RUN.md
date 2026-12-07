# Correr BÃ³veda en tu máquina (de punta a punta)

Guía para levantar el backend y ver las dos apps en simulador/emulador. Para probar el flujo completo (incluido el borrado unilateral entre dos personas) conviene correr **dos clientes a la vez**: por ejemplo iOS + Android, o dos simuladores iOS.

---

## 1. Backend (necesario para todo)

Requiere Node.js ≥ 22.5.

```bash
cd backend
./start.sh          # genera claves en .env la 1ª vez, instala deps y levanta en :3000
# (otro puerto)  PORT=4000 ./start.sh
```

El script crea `.env` con `MASTER_KEY` y `JWT_SECRET` la primera vez y las **reutiliza** después (deben ser estables: si se pierden, los datos cifrados son irrecuperables). Comprobá que responde: `curl http://localhost:3000/health` → `{"ok":true}`.

> Alternativa manual: `npm install` y `npm start` (con `MASTER_KEY` y `JWT_SECRET` exportadas).

---

## 1·bis. Probarlo YA en el navegador (sin Xcode ni Android Studio) ⭐

El backend sirve un **cliente web real** con el mismo cifrado E2EE que las apps nativas (WebCrypto en el navegador). Es la forma más rápida de probar todo el flujo:

1. Levantá el backend (`./start.sh`).
2. Abrí **http://localhost:3000** en una ventana normal del navegador → ese es el usuario **A**.
3. Abrí **http://localhost:3000** en una ventana de **incógnito/privada** → usuario **B** (almacenamiento separado).
4. En A: registrate, guardá la frase de recuperación, y creá un código de invitación.
5. En B: registrate e ingresá el código. Volvé a la ventana A un momento (reparte la clave a B).
6. Subí una foto, confirmala en ambas ventanas, vela, y probá **Revocar y borrar todo**: desaparece en las dos.

Requiere un navegador moderno (Chrome/Safari/Firefox recientes; usa X25519 de WebCrypto). Todo el cifrado ocurre en tu navegador: el servidor solo ve ciphertext.

`npm test` corre las 3 suites (backend E2EE, cripto web, y el flujo web de dos clientes contra el servidor).

> Mientras desarrollás, las apps hablan por HTTP con tu máquina. En producción es HTTPS (ver `DEPLOY.md`).

---

## 2. App iOS (simulador)

Necesitás Xcode. El proyecto se genera con **XcodeGen** desde `ios/project.yml`:

```bash
brew install xcodegen          # una sola vez
cd ios
xcodegen generate              # crea AppParejas.xcodeproj
open AppParejas.xcodeproj
```

- `Session.baseURL` ya apunta a `http://localhost:3000` (el simulador comparte la red con tu Mac).
- Elegí un simulador de iPhone y dale ▶ (⌘R).

Si no querés usar XcodeGen: creá un proyecto iOS App (SwiftUI) en Xcode, borrá el `ContentView.swift` y agregá los archivos de `ios/AppParejas/` + el `Info.plist`.

---

## 3. App Android (emulador)

Necesitás Android Studio.

```bash
cd android
# Abrí esta carpeta desde Android Studio: File > Open > .../BÃ³veda/android
```

- Al abrir, Android Studio descarga el Gradle wrapper y sincroniza. (Si preferís CLI y tenés Gradle: `gradle wrapper` y luego `./gradlew installDebug`.)
- `Api.baseUrl` ya apunta a `http://10.0.2.2:3000`, que en el emulador es el localhost de tu PC.
- Elegí un emulador y dale ▶.

---

## 4. Probar el flujo completo (dos clientes)

1. En el **cliente A**: registrate (marcá mayor de edad) → "Crear código de invitación". Anotá el código.
2. En el **cliente B**: registrate con otro email → ingresá el código → "Unirme".
   - **E2EE:** tras unirse B, volvé al **cliente A** (que invitó) y dejá que sincronice (la pantalla de la bóveda hace un refresh). A le reparte la clave de cifrado a B de forma segura. Recién entonces B puede ver/subir. Es una propiedad del E2EE: la clave la entrega quien la tiene, no el servidor.
3. En cualquiera (con la clave ya repartida): tocá **+ Subir** y elegí una foto (se cifra en el dispositivo y sube cifrada).
4. La foto aparece como *pendiente*. Tocala en **ambos** clientes para confirmarla como íntima → pasa a *compartida*.
5. Abrila para verla (sin opción de descargar/compartir; en Android la captura está bloqueada).
6. En **Ajustes → Revocar y borrar todo** (en cualquiera de los dos): con ventana de gracia verás el countdown y podés cancelar; sin ventana, se borra al instante.
7. Observá que el **otro** cliente pierde el acceso: la bóveda queda destruida para ambos.

---

## Problemas comunes

- **La app no conecta:** verificá que el backend esté corriendo y la `baseURL` (iOS `localhost`, Android `10.0.2.2`). En dispositivo físico usá la IP de tu máquina en la red local.
- **HTTP bloqueado:** iOS usa `NSAllowsLocalNetworking` (en el Info.plist), Android `usesCleartextTraffic=true` (en el manifest). Ambos son solo para desarrollo.
- **Sesión persistida:** las apps guardan el token (Keychain / EncryptedSharedPreferences). Para empezar de cero, desinstalá la app del simulador/emulador.
