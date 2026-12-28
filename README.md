# dtctl Mobile

Native Android (Kotlin + Jetpack Compose) companion to [dtctl](https://github.com/Dynatrace/dtctl).
It calls the Dynatrace platform APIs directly; it does not run the dtctl binary.

## v0.1 features
- **Contexts:** named environment URL + platform token, stored encrypted (Android Keystore). Switch from the top bar.
- **Health:** checks token/document access, DQL access, and settings access, with timings.
- **Browse:** notebooks and dashboards (Document API, search by name, JSON view of content);
  **Synthetic** and **RUM** (Settings API: schemas are discovered at runtime by matching `synthetic` / `rum`
  in the schema id or name, then objects are listed and shown as JSON).
- Read-only. No create, edit or delete.

## Build
Open this folder in Android Studio (Koala or newer, JDK 17+) and let it sync, then run on a device/emulator (API 26+).
Not yet compiled or run: this was written without an Android SDK on the authoring machine.

## Token
Create a platform token in Dynatrace with read scopes:
`document:documents:read`, `settings:objects:read`, `settings:schemas:read`,
`storage:events:read`, `storage:buckets:read`. URL form: `https://<env>.apps.dynatrace.com`.

## Known limits
- Platform token only; no OAuth login flow yet.
- Synthetic/RUM discovery depends on which settings schemas the tenant exposes; DQL-based views of
  `user.sessions`, `user.events` and synthetic results are the natural next step (`DtClient.dql` is ready).
