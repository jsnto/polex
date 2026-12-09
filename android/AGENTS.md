# AGENTS.md — android/

PoleX Android app. Kotlin, Jetpack Compose (Material 3), OkHttp,
Glance widget, WorkManager. `minSdk 26`, `targetSdk 34`.

## Build

Prefer Docker — no local JDK/Android SDK needed. Repo helper script is the
entry point (`scripts/build-apk.sh`; from the repo root):

```sh
./scripts/build-apk.sh               # debug APK via docker compose
./scripts/build-apk.sh release       # release APK (stable release key)
./scripts/build-apk.sh local debug   # local gradle (needs JDK 17 + wrapper)
```

It wraps Docker with a hardened flow (see the script for details):
`down -v` (drops the container **and** the `gradle-cache` volume),
`build --no-cache apk` (forces `COPY . .` to re-copy the current source —
`android/.dockerignore` keeps host `app/build/`, `.gradle/`, `dist/` and
`local.properties` out of the image), then a **source-fingerprint gate**
(md5 of `app/src/**` on the host vs. in the image; aborts if they differ)
before `up apk` runs the compile. `TASKS` is still interpolated, so the host
env var overrides the default `assembleDebug`. `Dockerfile` provides
JDK 17, Android SDK 34 and Gradle 8.7 (the repo has no gradle wrapper; the
container supplies Gradle). APKs are copied to `dist/`; the `gradle-cache`
volume (re-created each run) caches dependencies.

Local build instead:

```sh
# one-time if no wrapper is present:
gradle wrapper --gradle-version 8.7
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/polex-debug.apk
```

Or open `android/` in Android Studio. JVM unit tests live in `app/src/test/`
(run per the root `AGENTS.md`); the emulator smoke test is
`./scripts/test-emulator.sh` (repo root; Windows equivalent:
`scripts\windows\test-emulator.ps1`) — it boots the
emulator via `docker-compose.emulator.yml`, installs the APK, launches
`MainActivity`, and asserts the app window is focused + no fatal logcat
errors. Prefer that over manual runs when verifying app changes.

## Source layout (`app/src/main/java/com/polex/app/`)

| File               | Role                                                                 |
|--------------------|----------------------------------------------------------------------|
| `MainActivity.kt`  | Entry point. Enqueues the periodic `StatusWorker`, restores `Api.authToken` from Prefs, hosts the Compose root (`PoleXApp`) which routes login ↔ main/settings/server-detail (routes 0/1/2/3; `detailId` holds the selected server) |
| `MainScreen.kt`    | Dashboard. Polls `GET /api/status` every 15 s while connected (while disconnected the `ConnSupervisor` backoff — 10 s doubling per failed check, capped at 60 s — decides the next check, which is what recovers the UI automatically when the backend returns) and supports **pull-to-refresh** (a `Box(Modifier.pullToRefresh)` wrapping the list; the spinner flag `isRefreshing` is only set by the pull — `pullRefresh()` — not by the auto-refresh/toolbar `refresh()`). The list is a plain `Column` + `verticalScroll`, **not a `LazyColumn`**: with a short list that fits on screen a `LazyColumn` produces no overscroll, so `pullToRefresh` would never trigger. Switch back to `LazyColumn` only if the server list ever grows large (pull-to-refresh will then need the list to be scrollable). Server cards (show the check method — `tcp :port` vs `ping` — plus latency/offline). **Tapping a card calls `onOpenServer(id)`** (routes to the detail page); the **`PowerButton`** (shared power-toggle composable — the stroke power symbol tinted green online / red offline, dimmed when the action for the current direction is unavailable) is the single power control: online → confirmation dialog "Power off <server>?" → `Api.sendShutdown` (enabled only when `sshConfigured()` — dimmed like the old Shutdown button otherwise), offline → dialog "Send wake to <server>?" → `Api.sendWol` (enabled only when a MAC is set). On each successful poll also writes the widget cache and calls `ServerWidget.refreshAll`. The header's `ConnectionIndicator` (green/red/gray light from the `ConnStatus` state in ConnStatus.kt, content description "Backend connection: valid / …last check failed / …checking") and the grayed-out read-only list (alpha 0.4, "Backend unreachable — …" banner, cards + power buttons disabled) carry the disconnected state; the list is seeded from the widget cache (`cachedStatusList`) so it is never emptied. The full-screen `DisconnectedScreen` no longer shows on the dashboard (detail page only) |
| `ConnStatus.kt`      | Connection state machine: `ConnStatus` enum (CHECKING / CONNECTED / DISCONNECTED) with the indicator content-description, gray-out and color derivations; `ConnSupervisor` (finished fetch-cycle outcome → state, backoff between checks while disconnected — 10 s doubling per failure, capped at 60 s — and automatic recovery on the first success); `cachedStatusList(context)` (last known status from the widget cache, seeds the grayed-out list). Pure JVM; tests in `ConnSupervisorTest.kt` |
| `ServerDetailScreen.kt` | Per-server page reached by tapping a dashboard card. Polls `GET /api/status` and shows the one matching `serverId`: live status (online/latency/last checked/last wake/last shutdown), the configured settings (read-only, incl. SSH user/key/password and the power off command) with an **Edit settings** button that reuses `EditServerScreen`, and the shared `PowerButton` toggle. Route 3; `onAuthError` on 401. A `BackHandler` makes system back return to the dashboard (or out of the edit form) instead of exiting the app |
| `SettingsScreen.kt`| Minimal settings menu (Backend / Servers / Widget / Update / Log out) + sub-screens: `BackendScreen` (URL editor), `ServersScreen` (list + Add/Edit/Delete + **drag-and-drop reorder** via a `DragIndicator` handle → `POST /api/servers/reorder`, `commitOrder()`), `WidgetScreen` (widget display settings, app-local in `Prefs`: 1/2-column grid mode + which servers to show — default 1 column/all; a change refreshes the widget immediately; the render logic is pure, in `WidgetContent.kt`), `UpdatePane` (self-update: check the app's own public GitHub releases for a newer build, download the newest release's `.apk` asset with progress, install it through the platform installer — the engine is `UpdateManager.kt`, the version/parse domain `UpdateCheck.kt`), `EditServerScreen` (new via POST, edit via `PUT /api/servers/:id`, with a **Use ping (ICMP)** `Switch` that sets `check` = `ping`/`tcp` and disables the port field, plus optional **SSH user** / **SSH key path** / **SSH password** fields that enable the backend's SSH power-off (user plus a key path and/or password — the backend rejects an incomplete subset) and an optional **Power off command** field (the command sent over SSH on power off; empty = the backend default). Local navigation only (no router); the "new server" sentinel is `SrvEntry(id = 0)`. A `BackHandler` makes system back walk sub-screens (edit → servers → menu → dashboard) instead of exiting the app |
| `LoginScreen.kt`   | Username/password form + **remember me** checkbox (sends `remember: true` for a 30-day token) → `POST /api/login`; stores the token in `Prefs` + `Api.authToken`. Also holds the only pre-login way to set the backend URL (collapsible **Backend URL…** field — needed because the default is the emulator loopback and Settings is unreachable before login) |
| `Api.kt`           | Blocking OkHttp client (`Api.get/post/put/delete` → `Result(code, body)`); sends `Authorization: Bearer <Api.authToken>` when set. Always call via **`Api.safe { … }`** (runs on the IO dispatcher, maps connection failures to `Result(-1, …)` so callers branch on `code` alone); `Api.sendWol(context, id)` is the WOL POST helper and `Api.sendShutdown(context, id)` the clean-SSH-shutdown POST helper. Raw OkHttp must never be touched from UI code |
| `Prefs.kt`         | SharedPreferences: backend base URL, auth token, cached `/api/status` JSON (also read by the widget) |
| `Model.kt`         | `SrvStatus` / `SrvEntry` (+ `check` field, `"tcp"`/`"ping"`; + `sshUser`/`sshKeyPath`/`sshPassword`/`poweroffCommand`, `lastShutdownAt`) + JSON (org.json) parse/format helpers; `serverToJson(name, ip, mac, port, check, sshUser?, sshKeyPath?, sshPassword?, poweroffCommand?)`, `reorderJson(ids)`, `parseOk(body)` (`"ok"` flag), `sshConfigured()` (user plus a key path and/or password — mirrors the backend predicate), `effectivePoweroffCommand()` (per-server `poweroffCommand` or the default `DEFAULT_POWEROFF_COMMAND` = `sudo systemctl poweroff`), `parseEpoch`/`relativeTime` |
| `ServerWidget.kt`  | Glance `GlanceAppWidget` (`ServerWidget`) + `ServerWidgetProvider`. Offered at **1×1 (default, `targetCellWidth/Height = 1`) and 2×1 on every launcher, plus 1×2/2×2 on short-row launchers (row pitch <80dp, e.g. One UI)** (`polex_widget_info.xml`: `resizeMode=horizontal|vertical` + 40×40 dp floor + 190×80 dp caps → 1-2 columns × 1 row at row pitch ≥80dp, 1-2 × 1-2 rows below): a colored `N/M UP` hero row (16 sp) with the `updated HH:mm` freshness line under it, then a grid of server cells (dot + name) in the Prefs column mode (Settings → Widget; default 1 column — one row per server — or 2 columns, each row two equal `defaultWeight` half-Columns that reflow across the 2×1 span): names are shown in FULL — no ellipsis — each cell's font scales 10sp→6sp against the pinned width budget (tightest 1×1 width 89dp: 66dp 1-col / 27dp 2-col — the launcher's instance options carry the cell position (`cellX`), not the span, so the narrow budget is the only one guaranteed to fit every placement), and a name that still overruns the budget at its rendered size wraps to its real line count (the wrap line count is the REAL wrapped count of the text at the rendered size — StaticLayout word-wrap at the budget width, system font scale included — and the font steps down while it exceeds the two-line wrapped row, to the 6 sp floor), its row priced at the line boxes at the rendered size (`ceil(1.5 × lines × font × scale)`); offline = red dot + red name — the `off` label drops at 1×1; the grid renders the FULL list — every server, no `+N more` overflow (a host allocation too short for the list is clipped at the bottom by the launcher, the hero + first rows stay visible); Glance layouts cap at 10 children (children beyond it are silently truncated — which would hide servers), so the rows render directly in the root Column only while hero + freshness + rows ≤ 10, else a nested grid Column carries them in 10-row group Columns (see the class KDoc). Rows are fixed dp heights (18 dp hero, 10 dp freshness, 12 dp grid rows for single-line names at the default font scale — the pin scales by the system font scale; wrapped-name rows price `ceil(1.5 × lines × font × scale)` — the per-row sum feeds the short-cell fit) — Glance 1.1.0's `TextStyle` has no `lineHeight`, so the fixed heights are the only lever to keep the rows tight in the ≈89 dp cell. Whole widget is `clickable` → `actionStartActivity` opens `MainActivity`. Renders from the Prefs cache, never from the network |
| `UpdateCheck.kt`  | Self-update pure domain (JVM, no Android): `releaseVersion` (strips a tag's leading `v`/`V`), `releaseIsNewer` (strictly-newer via the numeric per-component `compareVersions` in Versions.kt — never a string compare), the org.json parse of the public GitHub `/releases/latest` response (`parseLatestRelease` → `LatestRelease` + `ReleaseAsset`; `pickApkAsset` = the first `.apk` asset, no hard-coded name), and the `UpdateState` lifecycle |
| `UpdateManager.kt` | The settings "Update" area's engine: the tokenless OkHttp fetch of the app's own public GitHub releases (`GET /releases/latest`, unauthenticated — the repo is public), the streamed APK download with progress, the `FileProvider` uri + install intent, and the `REQUEST_INSTALL_PACKAGES` gate (the one-time "install unknown apps" settings flow; the activity-resume retry hook is wired in `MainActivity.onResume`). The process-wide holder is the `Updates` object (the app has no ViewModel) |
| `StatusWorker.kt`  | WorkManager `CoroutineWorker`; fetches status, writes cache, calls `ServerWidget.refreshAll`. Two triggers: the 15-min periodic job and `enqueueNow` (one-shot) fired by the widget's system tick **and** by the `WidgetAlarm` inexact alarm |
| `WidgetAlarm.kt`   | Self-rescheduling **inexact** alarm (~15 min, `setAndAllowWhileIdle`, no permission) + `WidgetRefreshReceiver` that calls `StatusWorker.enqueueNow` and re-arms itself. Belt-and-braces against the system deferring the WorkManager periodic job (which is what left the widget stale until the app was opened). Scheduled once in `MainActivity.onCreate` |

## Architecture rules

- **Networking**: use `Api.safe { Api.… }` for every network call (runs on
  the IO dispatcher; connection failures become `Result(-1, message)` so
  callers can branch on `Result.code` without try/catch). The UI never
  touches OkHttp directly. `Api.base(context)` reads the configured URL.
- **Auth flow**: token lives in `Prefs` (survives process death) and is
  mirrored into `Api.authToken` (in-memory, used by the HTTP client) —
  `MainActivity.onCreate` restores it, `LoginScreen` sets it after login,
  logout/401 clears both. `MainScreen` treats a 401 from `/api/status` as
  "re-login" (calls `onAuthError`); the backend returns 401 for any
  protected route with a missing/invalid/expired token, and tokens die on
  backend restart (in-memory sessions in `backend/auth.go`). The remember-me
  checkbox requests a longer-lived token (`remember: true` → `POLEX_REMEMBER_TTL`,
  default 30 days) but stores it in the same `Prefs` key as any other token.
  `Api.request` adds the header whenever `authToken` is non-null — including
  on the login call itself, which is harmless because `/api/login` is public
  and only checks username/password.
- **Widget data path**: the cache is kept fresh by `StatusWorker` (three
  triggers: the 15-min periodic job, the widget's 30-min system tick →
  `enqueueNow`, and the `WidgetAlarm` ~15-min inexact alarm →
  `enqueueNow`) and `MainScreen` (every successful in-app poll). All go
  `Prefs.setCache` → `ServerWidget.refreshAll` (companion helper wrapping
  the `updateAll` suspend extension). The widget itself must never do
  network I/O.
  `ServerWidgetProvider` is the `BroadcastReceiver` declared in
  `AndroidManifest.xml` (`@xml/polex_widget_info`).
- **Config**: the backend URL lives only in `Prefs` (default
  `http://10.0.2.2:8080` = emulator host loopback). Plain HTTP is intentional
  for LAN use (`usesCleartextTraffic=true`); don't "fix" this.
- **Contract**: JSON field names in `Model.kt` must match the backend's
  `StatusView`/`Server` structs in `backend/main.go` (both now carry a
  `check` field: `"tcp"` default / `"ping"`); auth responses in
  `LoginScreen.kt` must match `backend/auth.go` (`{ok, token}` / 401
  `{ok:false,error}`). Check the backend README when changing either.
- **Power flow**: the shared `PowerConfirmDialog` + `sendPowerAction` in
  `Power.kt` (the dashboard and detail page each keep their own `powerBusy`
  flag and dialog state); the power button's direction follows the server's
  current online state — offline: `Api.sendWol(context, id)` →
  `POST /api/servers/:id/wol`; online: `Api.sendShutdown(context, id)` →
  `POST /api/servers/:id/shutdown` (sends the server's poweroff command over
  SSH — default `sudo systemctl poweroff`; key then password auth). Success = `code in 200..299 && parseOk(body)`
  (both endpoints return HTTP 200 even when the action fails — branch on
  `ok`). The control is the shared `PowerButton` composable (the stroke
  power symbol from `ic_power.xml`, tinted green/red by online status,
  dimmed for the unavailable direction) in `MainScreen.kt`, reused by the
  server detail page.
- **Server reorder**: `ServersScreen` reorders a local `servers` list live
  during the drag (a `DragIndicator` handle runs `pointerInput` +
  `detectDragGestures`; per-row height from `onSizeChanged` sets the move
  threshold; each step calls `moveServer(index, ±1)`) and commits on release
  via `commitOrder()` →
  `POST /api/servers/reorder` with `reorderJson(ids)`. Rows are keyed by
  `id` so the in-flight drag survives list reordering; a failed commit
  re-fetches the server order to roll back. Keep the list order as the single
  source of truth (the backend persists it). Import packages (verified against
  the real artifacts): `detectDragGestures` ← `foundation.gestures`,
  `pointerInput` ← `ui.input.pointer`, `onSizeChanged` ← `ui.layout`.
  **Material3 `pullToRefresh` lives in a subpackage**:
  `import androidx.compose.material3.pulltorefresh.pullToRefresh` (not
  `androidx.compose.material3`). In material3 **1.3.0** (BOM 2024.09.02)
  the signature is `Modifier.pullToRefresh(isRefreshing: Boolean,
  state: PullToRefreshState, enabled: Boolean = true, threshold: Dp, …,
  onRefresh: () -> Unit)` — `state` is required (pass
  `remember { PullToRefreshState() }`) and **`onRefresh` is NOT suspend**
  (unlike the old `PullToRefresh` composable), so it must `scope.launch` the
  fetch rather than call a suspend function directly.
  **Do not use `return@onDrag`** inside the `onDrag` lambda — the
  named-argument-as-label doesn't resolve for a suspend lambda passed by named
  argument (compiles to `Unresolved reference: @onDrag`); guard with
  `if (threshold > 0f) { … }` instead.

## Gotchas

- **Stale Docker builds**: `scripts/build-apk.sh` deliberately does
  `down -v` + `build --no-cache` + an md5 source-fingerprint gate (host
  `app/src/**` vs. in-image) before compiling, because a reused container /
  cached `COPY` layer / poisoned `gradle-cache` volume has repeatedly caused
  `e:` errors pointing at *old* source. If a build error names a line that
  doesn't match the on-disk file (e.g. an import on a line that's now
  something else), the container ran stale source — re-run the script (it
  now aborts loudly on mismatch instead of compiling stale code). Don't
  "optimize" the `--no-cache`/`-v`/fingerprint steps away.
- APK output names are **`polex-debug.apk` / `polex-release.apk`** (not the
  AGP default `app-debug.apk`), set by the `androidComponents { onVariants }` block in
  `app/build.gradle.kts` (it must cast to `VariantOutputImpl` — the public
  AGP 8 API has no `outputFileName`). `scripts/build-apk.sh`, the emulator
  test script and the READMEs all reference these names; don't "clean up"
  the rename block.
- **Release signing — one permanent key, kept OUTSIDE the repo** (pointer
  only, never committed): the stable polex release keystore lives in
  `/home/jasonto/polex-signing` on prod480 (0700 dir holding
  `polex-release.jks` + `keystore.properties`, both 0600; the dir's
  `README.md` owns the backup/loss rules). The `release` buildType uses a
  real `signingConfigs` block in `app/build.gradle.kts` that reads the
  store path from `POLEX_RELEASE_KEYSTORE` and the passwords from
  `POLEX_RELEASE_KEYSTORE_PROPS`. The Docker build mounts the signing dir
  read-only at `/release` (`android/docker-compose.yml`; the host location
  is overridable via `POLEX_SIGNING_DIR`) and exports the in-container
  paths as those env vars; `scripts/build-apk.sh` (and the Windows mirror)
  export them at the host paths for `local` release builds and refuse a
  release build early when the key is missing (the compose command does
  the same in-container for raw `docker compose up` invocations). If the
  env vars are nonetheless unset or the files absent, the release variant
  keeps an empty signing config — it must NEVER fall back to the debug
  keystore or regenerate a key: the per-build fresh debug key is what made
  the published v1.3/v1.4 APKs un-updatable on device
  (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Losing the key orphans every
  installed app (a re-signed app cannot update over the old one).
- Android JSON parsing uses `org.json` (built-in); the project does not use
  kotlinx.serialization or Gson — keep it that way unless asked.
- WorkManager periodic work has a **15-minute minimum interval** — periods
  below that throw at enqueue time. The app uses exactly 15 min. The system
  may still *defer* the job beyond that (doze/battery optimization), which
  is why `MainActivity` also schedules `WidgetAlarm` — a self-rescheduling
  **inexact** alarm (`setAndAllowWhileIdle`, ~15 min, no permission needed
  unlike exact alarms on 12+) whose receiver
  (`WidgetRefreshReceiver`, declared `exported=false` in the manifest)
  calls `StatusWorker.enqueueNow` and re-arms itself. Keep both refresh
  paths; removing the alarm makes the widget go stale until the app is
  opened. `MainScreen` additionally calls `ServerWidget.refreshAll` on
  every status poll (15 s while the app is open).
- **Glance widget API (1.1.0) — verified gotchas, do not regress**:
  - `GlanceAppWidget.provideGlance(context, id: GlanceId)` + `provideContent { }`
    (there is no `buildGlance` in the current API).
  - The receiver class extends `GlanceAppWidgetReceiver` and overrides
    `val glanceAppWidget` (`GlanceAppWidgetProvider` does not exist).
  - Use **Glance** composables inside the widget: `androidx.glance.text.Text`,
    `androidx.glance.layout.{Box,Column,Row,Spacer}` and `androidx.glance.layout`'s
    own modifier factories (`fillMaxSize`, `fillMaxWidth`, `padding`, `size`,
    `width`). Compose `foundation` composables/modifiers
    (`androidx.compose.foundation.*`, `androidx.compose.ui.Modifier`) do
    **not** type-check — `GlanceModifier` is a separate interface; start chains
    with `GlanceModifier.fillMaxSize()` etc.
  - `Text` takes color/fontWeight via `TextStyle(color = ColorProvider(...))`
    (`androidx.glance.unit.ColorProvider`) and `androidx.glance.text.FontWeight`
    (Glance has its own FontWeight — the Compose one does not type-check),
    not `color =`/`fontWeight =` parameters.
  - `updateAll` is a *suspend extension* on `GlanceAppWidget` — it needs an
    instance receiver; callers use the `ServerWidget.refreshAll(context)`
    companion helper.
  - There is no `ForEach`; iterate with a plain `items.forEach { }`. Note
    Glance `Column` supports at most 10 children.
  - Glance `Box` requires an explicit `content` lambda (even if empty: `{}`).
  - `background` takes a color only (no `shape` parameter).
  - To make the widget open the app there is **no `launchApp` in 1.1.0**
    (verified absent from the glance + glance-appwidget jars). Use
    `androidx.glance.action.clickable` +
    `androidx.glance.appwidget.action.actionStartActivity(Intent(context,
    MainActivity::class.java))` on the root Column's modifier. The widget is
    intentionally compact — default 1×1 cell (`targetCellWidth/Height = 1` in
    `res/xml/polex_widget_info.xml`), offered at 2×1 as well (and at
    1×2/2×2 on short-row launchers — `resizeMode=horizontal|vertical`):
    colored `N/M UP` hero + freshness line
    over a 1- or 2-column dot+name grid (the Prefs display mode, default 1)
    showing the full server list (no `+N more` overflow). Keep it that way.
  - `Text` in 1.1.0 has **no `overflow` parameter** (only `text`, `modifier`,
    `style`, `maxLines`) — the widget's full-name render handles long names
    instead: it sets `maxLines` to the name's MEASURED wrapped line count so
    the name wraps in its row (priced into the row height) rather than
    truncating (see `WidgetContent.kt`).
    `Box`'s alignment param is `contentAlignment`, not `alignment`.
  - There is **no vertical spacing between server rows** (rows are placed
    back-to-back; no per-row padding). Glance `TextStyle` has no
    `lineHeight`, so the row-to-row gap is controlled by the fixed dp row
    heights (the `WIDGET_*_HEIGHT_DP` constants in `WidgetContent.kt` —
    hero 18 / freshness 10 / grid row 12 / overflow 10 dp — read by
    `ServerWidget.kt`) — don't add per-row `padding`.
- Res files: `res/xml/polex_widget_info.xml` (widget metadata),
  `res/layout/widget_preview.xml` (widget preview), launcher icon is adaptive
  (`mipmap-anydpi-v26` + `drawable/ic_launcher_foreground.xml`), and
  `res/drawable/ic_power.xml` — the stroke-based power symbol (open circle +
  vertical line, 1.5 stroke) used by `PowerButton` via `painterResource`.
  It's a stroke drawable tinted by Compose `tint`; the `strokeColor` in the
  file is just a placeholder.
