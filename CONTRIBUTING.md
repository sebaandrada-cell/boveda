# Contributing

Thanks for taking the time. Bóveda is maintained by one person in spare time, so replies can take a few days.

## Before you start

- For anything larger than a small fix, open an issue first so we can agree on the approach.
- Security problems go through [`SECURITY.md`](SECURITY.md), never a public issue.
- Changes to the encryption (`backend/src/crypto.js`, `backend/reference/clientcrypto.mjs`, `backend/public/cryptoweb.js`, `android/.../Crypto.kt`, `ios/.../Crypto.swift`) must keep the platforms interoperable and update [`docs/E2EE-SPEC.md`](docs/E2EE-SPEC.md).

## Development

Backend (Node.js 22.5+):

```bash
cd backend
npm install
npm test
```

All backend suites must pass. New behaviour needs a test in `backend/test/`.

Android: open `android/` in Android Studio. Unit tests:

```bash
cd android
./gradlew testDebugUnitTest
```

User-facing text lives in Spanish and English; add both.

## Pull requests

- Branch from `main` and open the PR against `main`.
- Keep PRs small and focused; describe what changes for the user.
- Never commit secrets, keystores, `.env` files or `google-services.json`. A gitleaks check runs on every PR.
- Sign off each commit (`git commit -s`). By doing so you certify the [Developer Certificate of Origin](https://developercertificate.org/): you wrote the change or have the right to submit it under this project's license (AGPL-3.0).
