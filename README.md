# dtctl Mobile

Native Android (Kotlin + Jetpack Compose) companion to [dtctl](https://github.com/Dynatrace/dtctl).
It calls the Dynatrace platform APIs directly; it does not run the dtctl binary.

## v0.1 features
- **Contexts:** named environment URL + credential, stored encrypted (Android Keystore). Switch from the top bar.
  Add a context by **browser sign-in** (OAuth, apps.dynatrace.com only) or by pasting a **platform token**.
- **Health:** checks token/document access, DQL access, and settings access, with timings.
- **Browse:** notebooks and dashboards (Document API, search by name, JSON view of content), SLOs, workflows
  (search by name), Grail buckets, and anomaly detectors.
- **Synthetic** and **RUM** each have two parts: *Live data* (canned DQL views with a 1h/24h/7d range) and
  *Configuration* (settings schemas discovered at runtime by matching `synthetic` / `rum`).
  - Synthetic views: HTTP monitors (availability, duration), browser monitors (success rate), failed browser runs.
  - RUM views: frontends (errors, requests, LCP), error groups, recent sessions.
- Read-only. No create, edit or delete.

## Build
Open this folder in Android Studio (Koala or newer, JDK 17+) and let it sync, then run on a device/emulator (API 26+).
Not yet compiled or run: this was written without an Android SDK on the authoring machine.

## Browser sign-in
Uses the same OAuth client, endpoints, PKCE flow and redirect (`http://localhost:3232/auth/login`) as the dtctl CLI;
the app listens on loopback port 3232 while you sign in in your browser, then keeps a refresh token (encrypted) and
renews the access token automatically. The consent screen shows "dtctl". Only the read scopes this app needs are requested.
If the app is killed while you are in the browser, sign in again.

## Token
Create a platform token in Dynatrace with read scopes:
`document:documents:read`, `settings:objects:read`, `settings:schemas:read`, `slo:slos:read`,
`automation:workflows:read`, `storage:bucket-definitions:read`, `storage:buckets:read`, `storage:events:read`,
`storage:metrics:read`, `storage:user.events:read`, `storage:user.sessions:read`, `storage:entities:read`
(`entityName()` in the HTTP monitor view needs the entities scope). URL form: `https://<env>.apps.dynatrace.com`.

## Known limits
- Browser sign-in works for `apps.dynatrace.com` only (dev/sprint and managed use a platform token).
- Browser sign-in borrows dtctl's registered OAuth client; Dynatrace could change or restrict it.
- DQL views scan Grail data, so the 7d range on RUM views can consume query budget on busy tenants.
- No free-form DQL editor (deliberately; canned views suit a phone better).
