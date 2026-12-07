# Compilar e instalar las apps en el celular

> Importante: los **binarios (APK / app de iOS) se generan en tu máquina** con Xcode / Android Studio. No se pueden compilar desde acá. Abajo están los pasos exactos. La web NO es para producción: solo las apps móviles.

Antes de compilar, apuntá las apps a tu servidor con HTTPS:
- **iOS** — `ios/AppParejas/API.swift`: `static let baseURL = URL(string: "https://parejas.duckdns.org")!`
- **Android** — `android/app/src/main/java/com/appparejas/Api.kt`: `baseUrl = "https://parejas.duckdns.org"`
(Y quitá los permisos de tráfico en claro de desarrollo: `NSAllowsLocalNetworking` en iOS y `android:usesCleartextTraffic` en Android.)

---

## Android — APK instalable (lo más rápido)

Podés generar un APK e instalarlo en cualquier Android sin pasar por Google Play.

**Con Android Studio (recomendado):**
1. Abrí la carpeta `android/` en Android Studio. Dejá que sincronice Gradle (descarga el wrapper).
2. Si vas a usar Google SSO: agregá las dependencias de Credential Manager (comentadas en `app/build.gradle.kts`) y tu Web Client ID (ver `docs/SSO.md`).
3. Menú **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. El APK queda en `android/app/build/outputs/apk/debug/app-debug.apk`.
5. Pasalo al teléfono (cable, Drive, etc.), abrilo y aceptá "instalar apps de orígenes desconocidos".

**Con línea de comandos:**
```bash
cd android
./gradlew assembleDebug          # genera app/build/outputs/apk/debug/app-debug.apk
# con el teléfono conectado por USB y depuración activada:
./gradlew installDebug           # lo instala directo
```

Para publicar en Google Play se necesita un APK/AAB firmado de release y una cuenta de Google Play Developer (USD 25 única vez).

---

## iOS — instalar en tu iPhone

Necesitás **Xcode** en una Mac.

1. Generá el proyecto:
   ```bash
   brew install xcodegen   # una vez
   cd ios && xcodegen generate && open AppParejas.xcodeproj
   ```
2. En Xcode → target **AppParejas** → **Signing & Capabilities**:
   - Elegí tu **Team** (con un Apple ID gratis alcanza para instalar en *tu propio* iPhone, válido 7 días).
   - Para **Sign in with Apple** agregá esa capability — requiere cuenta de **Apple Developer (USD 99/año)**. Sin ella, podés probar igual con email/contraseña y Google.
   - Para **Google Sign-In**, agregá el paquete `GoogleSignIn` (File → Add Packages) y configurá el Client ID (ver `docs/SSO.md`).
3. Conectá tu iPhone, seleccionalo como destino, y dale ▶ (Run). La app se instala en tu teléfono.
4. La cámara y la biometría **requieren un dispositivo real** (el simulador no tiene cámara ni Face ID real).

Para distribuir a otros (no solo tu iPhone) se usa **TestFlight**, que requiere la cuenta de Apple Developer.

---

## Qué necesitás de cuentas (resumen)

| Para | Cuenta | Costo |
|------|--------|-------|
| Probar el APK en tu Android | — | gratis |
| Probar en tu iPhone (7 días) | Apple ID gratis | gratis |
| Sign in with Apple | Apple Developer | USD 99/año |
| Google SSO | Google Cloud (OAuth client) | gratis |
| Publicar en App Store | Apple Developer | USD 99/año |
| Publicar en Google Play | Google Play Developer | USD 25 (única vez) |

---

## Recordatorio de seguridad ya implementado

- Las fotos **nunca se guardan** en el teléfono ni en la nube: se toman, se cifran y van directo al servidor cifrado. (Verificado: sin llamadas a galería/disco en el código.)
- **Android** bloquea capturas de pantalla (FLAG_SECURE). **iOS** no puede bloquearlas pero **avisa a todo el grupo** cuando alguien hace una.
- Cifrado E2EE: ni el servidor ni nadie sin la clave puede ver las fotos.
