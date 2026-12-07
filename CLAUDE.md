# Bóveda: instrucciones para Claude Code

Repositorio público. No escribas aquí datos internos: IPs del servidor, IDs de Play Console,
correos de testers, rutas del Mac ni nada de `.env`. Ese contexto está en la memoria del
proyecto, no en el repo.

## Reglas
- Rama por defecto: `main`. Ramas nuevas desde `main` y PRs contra `main`.
- Nunca subas secretos, keystores, `key.properties`, `.env`, `google-services.json` ni claves SSH.
  gitleaks corre en cada PR.
- Textos de la app siempre en español y en inglés.
- Cambios en el cifrado: mantener Android, web e iOS interoperables y actualizar `docs/E2EE-SPEC.md`.
- Cada versión nueva lleva su entrada en `CHANGELOG.md` (versionName y versionCode).

## Compilar y probar
- Backend: `cd backend && npm install && npm test` (Node 22.5+). Todas las suites deben pasar.
- Android: en la nube de Claude no se llega al SDK de Android; se compila en GitHub Actions
  (workflow «Android release bundle», `workflow_dispatch` sobre la rama) o en el Mac.
