# Configurar "Sign in with Google" — paso a paso

Esto se hace **una vez** en Google Cloud Console (gratis). El concepto clave que confunde a todos: en móvil, el **ID token** que valida el backend lleva como `aud` el **Web client ID** (no el de Android/iOS). Así que el backend usa el **Web client ID**, y cada app se configura con ese mismo Web client ID como "server client id".

## 1. Crear el proyecto y la pantalla de consentimiento

1. Entrá a https://console.cloud.google.com/ → creá un proyecto (ej. "BÃ³veda").
2. Menú → **APIs y servicios → Pantalla de consentimiento de OAuth**.
   - Tipo: **Externo**.
   - Completá nombre de la app, email de soporte y email del desarrollador.
   - **Scopes:** dejá solo los mínimos: `openid`, `email`, `profile` (alcanza con email).
   - Agregá tu email como **usuario de prueba** (mientras esté en modo testing).

## 2. Crear los Client IDs (3)

Menú → **APIs y servicios → Credenciales → Crear credenciales → ID de cliente de OAuth**:

1. **Web application** → nombre "BÃ³veda Web/Server".
   - Este es el que usa el **backend**. Anotá su Client ID: termina en `.apps.googleusercontent.com`.
2. **Android** → nombre "BÃ³veda Android".
   - Package name: `com.appparejas`
   - SHA-1: el de tu clave de firma. Para debug:
     ```
     keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android | grep SHA1
     ```
3. **iOS** → nombre "BÃ³veda iOS".
   - Bundle ID: `com.appparejas.app`

## 3. Configurar el backend

Poné el **Web client ID** (y opcionalmente los de iOS/Android, separados por coma) en `.env`:
```
GOOGLE_CLIENT_ID=TU_WEB_CLIENT_ID.apps.googleusercontent.com
```
> El backend ya acepta varias audiencias separadas por coma, por si algún SDK emite el token con el client id de la plataforma:
> `GOOGLE_CLIENT_ID=WEB_ID.apps...,IOS_ID.apps...,ANDROID_ID.apps...`

Reiniciá el backend. (Con la variable puesta, `POST /auth/sso` deja de responder `sso_not_configured`.)

## 4. Wirear Android (Credential Manager)

En `android/app/build.gradle.kts`, descomentá las dependencias de SSO:
```kotlin
implementation("androidx.credentials:credentials:1.3.0")
implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
```
Y reemplazá el cuerpo de `GoogleSignInHelper.signIn` en `Auth.kt` por:
```kotlin
fun signIn(activity: FragmentActivity, onToken: (String?) -> Unit) {
    val WEB_CLIENT_ID = "TU_WEB_CLIENT_ID.apps.googleusercontent.com"
    val opt = com.google.android.libraries.identity.googleid.GetGoogleIdOption.Builder()
        .setServerClientId(WEB_CLIENT_ID)          // ← el Web client ID (define el aud del token)
        .setFilterByAuthorizedAccounts(false).build()
    val req = androidx.credentials.GetCredentialRequest.Builder().addCredentialOption(opt).build()
    val cm = androidx.credentials.CredentialManager.create(activity)
    kotlinx.coroutines.MainScope().launch {
        try {
            val res = cm.getCredential(activity, req)
            val cred = com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.createFrom(res.credential.data)
            onToken(cred.idToken)
        } catch (e: Exception) { onToken(null) }
    }
}
```

## 5. Wirear iOS (GoogleSignIn)

1. Xcode → File → **Add Packages** → `https://github.com/google/GoogleSignIn-iOS`.
2. En Info.plist agregá el `GIDClientID` (el **iOS** client ID) y el URL scheme inverso que te da Google.
3. En `Auth.swift`, reemplazá `GoogleSignInHelper.signIn` por:
```swift
import GoogleSignIn
// ...
GIDSignIn.sharedInstance.signIn(withPresenting: rootViewController) { result, _ in
    // serverClientID = Web client ID, configurado en GIDConfiguration, para que el idToken tenga ese aud
    completion(result?.user.idToken?.tokenString)
}
```
(El "Sign in with Apple" ya funciona sin SDK; solo necesita la capability en el target.)

## 6. Probar

- App → "Continuar con Google" → elegís cuenta → la app manda el idToken a `POST /auth/sso` → el backend lo valida y te loguea.
- Usuario nuevo: la app pide la fecha de nacimiento (18+) una vez.

Si el backend responde `invalid_sso_token` con `bad_aud`, casi siempre es que el `aud` del token no coincide con `GOOGLE_CLIENT_ID` → asegurate de usar el **Web client ID** como `serverClientId`/`GIDClientID server` y en el `.env`.
