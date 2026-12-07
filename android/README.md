# Couples App — Android (Kotlin / Jetpack Compose)

Source code for the Android app. Implements the main flow against the backend:
onboarding + age verification → pair → upload (encrypted) → catalog → view → unilateral deletion.

## Files

- `MainActivity.kt` — Entry point; activates **FLAG_SECURE** (blocks screenshots, recording, and multitasking preview).
- `Api.kt` — Dependency-free HTTP client; reflects backend endpoints.
- `Ui.kt` — Compose screens + app state.
- `AndroidManifest.xml`, `build.gradle.kts` — Base configuration.

## How to open in Android Studio

1. Android Studio → **New → New Project → Empty Activity (Compose)**, package `com.appparejas`.
2. Replace generated sources with those from `app/src/main/java/com/appparejas/` and `AndroidManifest.xml`.
3. Use the provided `build.gradle.kts` (adjust versions if your environment differs).
4. In `Api.kt`, `baseUrl`:
   - Emulator: `http://10.0.2.2:3000` (points to your machine's localhost).
   - Physical device: your PC's IP on the local network.
5. For HTTP backend in development, add `android:usesCleartextTraffic="true"` to `<application>` in the manifest (or a `network_security_config`). In production: only HTTPS.
6. Run the backend (`cd ../backend && npm start`) and then ▶ in Android Studio.

## Security Notes (Android)

- **Blocked screenshots:** `FLAG_SECURE` prevents screenshots, screen recording, and multitasking previews. Stronger than iOS (which only detects). It does not prevent photographing the screen with another camera.
- **No export:** The viewer does not offer download/share/save options.
- **In-app camera:** The vault uses `TakePicture` with a `FileProvider` to capture photos at full resolution directly into the encrypted vault (nothing stays in the gallery).
- **Deletion countdown:** `PendingDestroyScreen` shows the grace window countdown with a cancel option.
- **Encrypted tokens:** `TokenStore.kt` uses `EncryptedSharedPreferences` (Android Keystore key) for the access JWT, refresh token, and X25519 private key. Access token auto-renews on 401.
- **Client-side E2EE:** `Crypto.kt` implements `docs/E2EE-SPEC.md` (X25519 with BouncyCastle + HKDF-SHA256 + AES-256-GCM), interoperable with iOS and reference Node. Encryption/decryption happens on device; the server only sees ciphertext.
- **Password login:** Email + password registration; on another device, `login` restores the private key with the password (PBKDF2WithHmacSHA256, interoperable with web/iOS).
- **Selective deletion:** "Delete this photo" button in the viewer (single, unilateral), in addition to "Revoke and delete all".
- **Multiple groups:** "Groups" screen to create (with name) or join by code; up to 5 members per group and up to 5 groups per user. Calls scoped by `vaultId`, DEK per group.
- **Grace deletion (60s) at 3 levels:** Individual photo, all group photos, or entire group; cancellable by the person who started it.
- **SSO + Biometrics (`Auth.kt`):** Sign in with Google via Credential Manager (using `androidx.credentials` + `googleid` and Web Client ID — see `docs/SSO.md`). Unlock with fingerprint/face (`BiometricPrompt`) on reopening; `MainActivity` is a `FragmentActivity`.
- **Gallery + Camera:** Take photos with the camera or upload from gallery (read-only).
- **Production pending:** Retrofit/OkHttp; move private key to Android Keystore with hardware backing.
