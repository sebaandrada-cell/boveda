# Bóveda (Our Vault)

A private photo vault for couples and small groups (up to 5 people), for Android. Photos are encrypted on the phone before they are uploaded, and anyone in the vault can delete a photo for everyone.

*Bóveda es una bóveda de fotos privadas para parejas o grupos pequeños. El código y la documentación interna están en español e inglés.*

## Status

- Closed testing on Google Play (Alpha). Current version: see [`CHANGELOG.md`](CHANGELOG.md).
- The encryption scheme is described in [`docs/E2EE-SPEC.md`](docs/E2EE-SPEC.md). It has **not** had an independent audit. Reviews are welcome: see [`SECURITY.md`](SECURITY.md).
- The web client in `backend/public` is kept for local development and tests. It is **not served in production** until it has a strict Content Security Policy.
- iOS code exists in `ios/` but is behind Android and has not been released.

## How it works

- Each vault has a random AES-256-GCM key (the DEK) generated on a phone.
- The DEK is sealed to each member's X25519 public key (sealed box, HKDF-SHA256). The server stores only ciphertext and sealed keys.
- A new member gets the vault key only after an existing member approves them on their phone ("Give access"), or by joining with the long invite code, which carries the key.
- Your private key never leaves the phone in a form the server can open. On a new phone you recover it with a recovery code shown once at sign-up; the password is only for signing in.
- Deleting a vault destroys its sealed keys and blobs (crypto-shredding). Deferred deletions are executed by a server-side sweeper even if nobody opens the app.
- Android blocks screenshots with `FLAG_SECURE`. Nothing stops someone from photographing the screen with another camera.

Known limits:

- There is no key verification between members yet (no safety numbers). At join time you trust the server not to swap a public key; the manual approval step reduces, but does not remove, that risk.
- Account recovery depends entirely on the recovery code. Lose it and a new phone cannot open old photos.

History of security fixes: [`docs/SECURITY-REVIEW.md`](docs/SECURITY-REVIEW.md) (June 2026 review) and the 0.19.0 entry in [`CHANGELOG.md`](CHANGELOG.md).

## Install

- **Google Play:** closed testing for now. Join via the website: https://sebaandrada-cell.github.io/boveda-web/
- **APK:** signed builds are attached to each [GitHub release](https://github.com/sebaandrada-cell/boveda/releases), with a SHA-256 checksum. The APK is signed with a different key than the Play version, so don't install it over the Play app. Sign-in with Google may not work in the APK; email sign-in does.

## Repository layout

```
android/   Kotlin + Jetpack Compose app (the one on Google Play)
backend/   Node.js + Express + SQLite API, web client for development (public/)
ios/       Swift / SwiftUI app (not released)
docs/      Specs, decisions (ADR-*), deployment and legal notes
```

## Run the backend locally

Requires Node.js 22.5 or newer (uses the built-in `node:sqlite`).

```bash
cd backend
npm install
cp .env.example .env   # fill in the values, instructions inside
npm start              # http://localhost:3000
npm test               # all backend test suites
```

More detail in [`docs/RUN.md`](docs/RUN.md) and [`docs/DEPLOY.md`](docs/DEPLOY.md).

## Build the Android app

Open `android/` in Android Studio, or see [`docs/BUILD.md`](docs/BUILD.md). Debug builds work without any signing key. Release builds need your own keystore in `android/key.properties`; it is never committed.

## Contributing

Issues and pull requests are welcome. Read [`CONTRIBUTING.md`](CONTRIBUTING.md) first. Please report security problems privately, as explained in [`SECURITY.md`](SECURITY.md), not in public issues.

## License

[GNU AGPL-3.0](LICENSE). If you run a modified version of the server for other people, you must offer them its source code.

The names "Bóveda" and "Our Vault" and the app's logo are not covered by the license. Forks are welcome under a different name and icon.
