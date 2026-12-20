# Bóveda — iOS (Swift / SwiftUI)

Código fuente de la app iOS. Implementa el flujo principal contra el backend:
onboarding + verificación de edad → emparejar → subir (cifrado) → catalogar → ver → borrado unilateral.

## Archivos

- `AppParejasApp.swift` — entrada; oculta el contenido en segundo plano (cortina de privacidad).
- `API.swift` — cliente HTTP + `Session` observable; refleja los endpoints del backend.
- `Views.swift` — todas las pantallas SwiftUI.

## Cómo abrirlo en Xcode

1. Xcode → **File → New → Project → iOS App** (Interface: SwiftUI, Language: Swift). Nombrá el target `AppParejas`.
2. Borrá el `ContentView.swift` generado y arrastrá los tres archivos de `AppParejas/` al proyecto.
3. En `API.swift`, ajustá `Session.baseURL`:
   - Simulador: `http://localhost:3000`
   - iPhone físico: la IP de tu Mac en la red local (ej. `http://192.168.1.20:3000`).
4. **Info.plist** (solo para desarrollo con backend HTTP): agregá *App Transport Security* permitiendo cargas locales, o usá HTTPS. En producción: siempre HTTPS.
5. Corré el backend (`cd ../backend && npm start`) y luego ⌘R en Xcode.

## Notas de seguridad (iOS)

- **Capturas de pantalla:** iOS no permite *bloquearlas*; solo detectarlas. El visor muestra un aviso cuando ocurre (`userDidTakeScreenshotNotification`). Comunicar esta limitación al usuario.
- **Segundo plano:** se cubre la UI con `PrivacyCurtain` para que no aparezca en el conmutador de apps.
- **Sin exportación:** el visor no tiene descargar/compartir/guardar a propósito.
- **Cámara dentro de la app:** la bóveda usa `CameraPicker` (UIImagePickerController, cámara) para *tomar* la foto en el momento; va directo a la bóveda cifrada sin guardarse en el carrete. (Principio: si se cargara una foto existente, ya viviría en otro lado.) Requiere dispositivo físico; el simulador no tiene cámara.
- **Countdown de borrado:** `PendingDestroyView` muestra la cuenta regresiva de la ventana de gracia con opción de cancelar.
- **Tokens en Keychain:** `Keychain.swift` guarda el access JWT y el refresh token cifrados (`...ThisDeviceOnly`). El access token se renueva automáticamente cuando una llamada devuelve 401.
- **E2EE de cliente:** `Crypto.swift` (CryptoKit) implementa `docs/E2EE-SPEC.md`: par X25519 con la privada en Keychain, sellado de la DEK y cifrado/descifrado de fotos en el dispositivo. El servidor nunca ve el plano. `Session` abre la DEK al sincronizar y lista quién espera la suya; se la da a mano con «Dar acceso» (`grantKey`), nunca sola, igual que Android y el cliente web.
- **Login con contraseña:** registro con email + contraseña; en otro dispositivo, `login` restaura la clave privada con la contraseña (PBKDF2-SHA256, interoperable con web/Android). La frase de recuperación queda como respaldo.
- **Borrado selectivo:** botón "Borrar esta foto" en el visor (borra una sola, unilateral), además del "Revocar y borrar todo".
- **Grupos múltiples:** pantalla "Grupos" para crear (con nombre) o unirse por código; hasta 5 integrantes por grupo y hasta 5 grupos por usuario. Las llamadas van scopeadas por `vaultId`, con DEK por grupo.
- **Borrado con gracia (60s) en 3 niveles:** foto individual, todas las fotos del grupo, o el grupo entero; cancelable por quien lo inició.
- **SSO + biometría (`Auth.swift`):** Sign in with Apple nativo (AuthenticationServices, sin SDK); Google requiere el paquete `GoogleSignIn` (SPM) + Client ID (ver `docs/SSO.md`). Desbloqueo con Face ID/Touch ID (`LocalAuthentication`) al reabrir la app. Sign in with Apple necesita la capability "Sign in with Apple" en el target (Apple Developer).
- **Galería + cámara:** se puede tomar foto con la cámara o subir desde la galería (acceso de solo lectura).
- **Requiere iOS 17+** (por `onChange` de dos parámetros).
