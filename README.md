# PoleX

Home-lab server status + Wake-on-LAN, from your phone.

- **Backend** (Go + Gin): keeps a configurable list of servers, checks each
  one on an interval (a TCP port connect, or an ICMP ping, per server),
  exposes status over REST, sends Wake-on-LAN "magic packets" on demand, and
  can power a server off cleanly over SSH (a per-server poweroff command —
  `poweroffCommand`, default `sudo systemctl poweroff` — sent over an SSH
  session, key auth with an optional password fallback; per-server opt-in via
  `sshUser` plus `sshKeyPath` and/or `sshPassword`).
- **Android app** (Kotlin, Jetpack Compose):
  - **login screen** — signs in via `POST /api/login` and stores the
    returned bearer token; every API call sends it, and a 401 from the
    backend returns the app to the login screen (token expires after
    `POLEX_TOKEN_TTL`, default 30 days). The **remember me** checkbox
    requests a longer-lived token (30 days, `POLEX_REMEMBER_TTL`);
  - dashboard that auto-refreshes (and refreshes when pulled down) and shows
    each server's status (online dot,
    latency, last wake time) with a single **power** button per server (the
    stroke-style power symbol — open circle with a vertical line — tinted by
    status: green when online, red when offline). The button is a toggle
    driven by the server's current state: **online → power off** (the
    server's poweroff command — default a clean `sudo systemctl poweroff` —
    sent over SSH; dimmed when the server has no SSH power-off
    configured) and **offline → power on** (a Wake-on-LAN magic packet; dimmed
    when no MAC is configured) — each direction asks for confirmation in a
    dialog ("Power off <server>?" / "Send wake to <server>?"); tapping a
    server opens a detail page with its live status and editable settings.
    The header carries a **connection indicator** — green when the last
    check reached the backend, red when the last check failed, gray while
    the first check is pending (content description "Backend connection:
    valid" / "…last check failed" / "…checking"). When the backend is
    unreachable the server list stays visible but **grayed out and
    read-only** (the last known state, seeded from the widget cache), and
    the app keeps re-checking automatically with a growing backoff
    (10 s, doubling per failed check, capped at 60 s) — when the backend
    returns the list un-grays and refreshes with no user action or app
    restart; the backend URL stays editable in settings at all times, and
    saving it starts a connection attempt against the new URL;
  - settings screen to configure the backend URL and add/remove/reorder
    servers (name, IP, MAC, check port, and the check method — TCP or ping),
    plus the **widget display** (grid layout — 1 or 2 columns — and which
    servers the widget shows; defaults: 1 column, all servers). The server
    list supports **drag-and-drop reordering**; all changes are
    POSTed to the backend. The menu footer shows the **app version**
    (`BuildConfig.VERSION_NAME` — the app keeps its own semver; its release
    tags + the Update flow are the self-update mechanism) and the backend's
    **build stamp** — commit SHA + build date (`GET /api/version`, injected
    at build time); the two are no longer compared against each other, and
    the footer warns only when the backend's **API contract version**
    (started at 1; the backend bumps it only when a change affects the app)
    is below the app's required minimum (helpers: `android/.../Versions.kt`,
    tests in `VersionsTest.kt`) — an unreachable backend shows "unreachable"
    and a pre-stamp backend shows "unknown", neither a gap;
  - a **home screen widget** (Glance) — a compact 1×1 or 2×1 (2 wide,
    1 tall) tile: a colored
    `N/M UP` + `updated HH:mm` hero over a dot + name server grid — one
    column (one row per server, the default) or two columns (dot + name
    pairs) per the **Widget** settings, which also choose which servers
    are listed (default: all). The grid lists ALL of its servers — there
    is no `+N more` truncation; offline servers in red. Tapping it opens
    the
    app. A background job (WorkManager + an inexact alarm, since the
    system may defer WorkManager periodic work) refreshes the widget
    roughly every 15 minutes, and the widget also refreshes whenever
    the app polls status.

## Quick start

```sh
./scripts/start-backend.sh               # start the backend (Docker or local Go)
./scripts/build-apk.sh                   # build the Android APK → android/dist/
adb install android/dist/polex-debug.apk  # install on a real device

./scripts/test-emulator.sh               # or smoke-test on a Dockerized
                                         # Android emulator (needs /dev/kvm)
```

`test-emulator.sh` builds the APK (if missing), starts the backend, boots an
emulator via `android/docker-compose.emulator.yml`, installs + launches the
app (which opens on the login screen — sign in with the `.env` credentials
to see the dashboard), checks that its window is focused and logcat has no
fatal crashes, and saves a screenshot to `android/dist/`. Flags: `--build`
(force rebuild), `--keep` (leave emulator/backend running), `--apk <path>`.

`build-apk.sh` forces a fresh Docker image every run (`down -v` +
`--no-cache`) and verifies the in-image source fingerprint matches the
working tree **before** compiling, so a stale cached source can never cause
mystery build errors (a `.dockerignore` keeps host build state out of the
image).

**Windows:** the same three actions have PowerShell versions in
`scripts/windows/` (Docker Desktop required):

```powershell
.\scripts\windows\start-backend.ps1
.\scripts\windows\build-apk.ps1                 # or -Task release
.\scripts\windows\test-emulator.ps1             # or -Build / -Keep / -ApkPath ...
```

## Project layout

```
backend/          Go + Gin REST API  (see backend/README.md, backend/AGENTS.md)
android/          Android app (Kotlin + Compose + Glance widget)
                  (see android/README.md, android/AGENTS.md)
scripts/          helpers: start-backend.sh, build-apk.sh, test-emulator.sh
                  (emulator-pipeline.sh is the shared in-container step the
                  emulator smoke test execs)
scripts/windows/  PowerShell equivalents: *.ps1 (Windows + Docker Desktop)
.github/          CI workflow: backend go vet + go test, Android JVM tests
AGENTS.md         guidance for AI coding agents working in this repo
```

## Backend

### Run

```sh
cd backend
go mod tidy
go run .            # listens on :8080, writes data.json
# or from the repo root (preferred; picks Docker or local Go automatically):
#   ./scripts/start-backend.sh
#   ADDR=":9000" CHECK_INTERVAL=5s ./scripts/start-backend.sh
```

Environment variables:

| Var              | Default | Meaning                                        |
|------------------|---------|------------------------------------------------|
| `ADDR`           | `:8080` | listen address                                 |
| `CHECK_INTERVAL` | `10s`   | how often servers are health-checked           |
| `WOL_BROADCAST`  | –       | extra WOL target address(es), comma separated  |
| `POLEX_USERNAME` | `admin` | login username                                 |
| `POLEX_PASSWORD` | `polex` | login password                                 |
| `POLEX_TOKEN_TTL`| `720h`  | how long an issued auth token stays valid      |
| `POLEX_REMEMBER_TTL` | `720h` | how long a "remember me" token stays valid    |

Login credentials come from a `.env` file: `cp backend/.env.example
backend/.env`, then edit `POLEX_USERNAME` / `POLEX_PASSWORD` (the file is
gitignored). If no credentials are set the backend warns loudly and runs
with the `admin`/`polex` defaults.

Server config is persisted in `backend/data.json` (seeded with two example
servers on first run — edit or use the app to change them).

### REST API

All routes except `GET /api/health` and `POST /api/login` require an
`Authorization: Bearer <token>` header (token from `/api/login`);
unauthenticated calls get `401`.

The route table below is the **single source of truth** for the route
list; `backend/README.md` points here instead of repeating it.

| Method | Path                | Description                                            |
|--------|---------------------|--------------------------------------------------------|
| POST   | `/api/login`        | `{username, password, remember?}` → `{ok, token}` |
| GET    | `/api/health`       | liveness (public)                                      |
| GET    | `/api/servers`      | configured servers                                     |
| POST   | `/api/servers`      | add server `{name, ip, mac?, port?, check?, sshUser?, sshKeyPath?, sshPassword?, poweroffCommand?}` |
| POST   | `/api/servers/reorder` | set display order `{order: [id, ...]}`          |
| PUT    | `/api/servers/:id`  | update server (an empty/absent `sshPassword` keeps the stored one)  |
| DELETE | `/api/servers/:id`  | remove server                                          |
| GET    | `/api/status`       | live status: `{id,name,ip,mac,port,check,sshUser,sshKeyPath,hasPassword,poweroffCommand,online,latencyMs,lastChecked,lastWolAt,lastShutdownAt}` (`hasPassword` is a masked presence indicator — the stored `sshPassword` value is never in this response) |
| POST   | `/api/servers/:id/wol` | send Wake-on-LAN packet to the server's MAC (the power button's **offline** direction) |
| POST   | `/api/servers/:id/shutdown` | clean SSH shutdown (sends the server's poweroff command, default `sudo systemctl poweroff`; key then password auth) (the power button's **online** direction) |
| GET    | `/api/version`        | build stamp + API contract `{"build":{"sha":"…","date":"…"},"contract":2}` (injected at build time; `backend/version.go`) |

WOL packets are sent via UDP to `255.255.255.255:9` **and** to the /24 subnet
broadcast of the server's IP (e.g. `192.168.1.255:9`), plus any addresses in
`WOL_BROADCAST`.

> **Important:** for WOL to work the backend must be on the same L2 network
> (VLAN/broadcast domain) as the target machine, and the target's NIC/BIOS
> must have Wake-on-LAN enabled.

### Power off over SSH

Servers with `sshUser` set plus at least one credential — `sshKeyPath` and/or
`sshPassword` — can be powered off cleanly from the app (the power button's
**online** direction: `POST /api/servers/:id/shutdown` runs the server's
poweroff command over SSH — the per-server `poweroffCommand` field verbatim
when set, the default `sudo systemctl poweroff` when left empty).
Credentials are tried in order, key first: the key is
offered, and if sshd rejects it (an authentication failure) the password is
offered next within the same handshake; a key file that fails to load
(missing/unreadable/invalid) falls back to the password on its own when one
is set, with the key error kept visible in the result; with no key path the
password is used directly. A non-auth failure (unreachable, OS not
responsive) never burns the password fallback. The
power button is dimmed for the power-off direction when the server has no SSH
config, exactly like Wake is without a MAC. The private key is a **file on
the backend host** — the config holds only its path (`sshKeyPath`, `~/...`
expanded); under Docker, mount the key dir into the container (see
`backend/docker-compose.yml`). The password is stored in the same per-server
config blob (bearer-token-protected home-lab config — no extra secret store).

The **default** command runs through sudo, so the target must let the SSH
user power off without a password prompt: either the SSH user is root, or
there is a passwordless sudoers rule for the exact command — e.g. an
`/etc/sudoers.d/polex` line granting NOPASSWD for the `poweroff`
subcommand only, using the systemctl path from `command -v systemctl`
on the target so the rule covers nothing else:

```
youruser ALL=(root) NOPASSWD: /usr/bin/systemctl poweroff
```

(Replace `youruser` with the server's `sshUser` and the path with the
target's `command -v systemctl` result; check the file with
`visudo -cf /etc/sudoers.d/polex`.) Without the rule, non-interactive
sudo fails — there is no TTY to prompt a password — and the app shows
sudo's error in the shutdown result. A custom `poweroffCommand` replaces
the whole command (the sudo setup above only concerns the default), so
whatever you set must run non-interactively and must actually power the
machine off.

Honest limits:

- **In-band only:** the shutdown works only while the target's OS and sshd
  are responsive. If the server is wedged or unreachable the endpoint
  reports it ("server unreachable or OS not responsive") instead of
  pretending — an out-of-band mechanism (BMC, smart plug) is the recovery
  path for that case.
- **Self-shutdown:** if the backend host is itself one of the servers,
  "command accepted; backend unreachable" is *expected* — the backend powers
  off mid-request and the app's connection indicator turns red (the
  dashboard list stays visible but grayed out and read-only while it
  auto-retries; the server detail page shows the disconnected/retry screen).
  The
  `lastShutdownAt` record is best-effort here: written after the run
  returns, in-memory only (cleared on restart), so it is often never
  written at all.

### Quick test

```sh
# login first (credentials from backend/.env):
TOKEN=$(curl -s -X POST localhost:8080/api/login \
  -d '{"username":"admin","password":"change-me"}' | jq -r .token)

AUTH="Authorization: Bearer $TOKEN"
curl -s -H "$AUTH" localhost:8080/api/status
curl -s -X POST localhost:8080/api/servers -H "$AUTH" -d '{"name":"nas","ip":"192.168.1.10","mac":"aa:bb:cc:dd:ee:01","port":22}'
# a ping-checked server (ICMP instead of a TCP port):
curl -s -X POST localhost:8080/api/servers -H "$AUTH" -d '{"name":"printer","ip":"192.168.1.40","check":"ping"}'
# reorder the server list (the app's drag-and-drop does this for you):
curl -s -X POST localhost:8080/api/servers/reorder -H "$AUTH" -d '{"order":[2,1]}'
curl -s -X POST localhost:8080/api/servers/1/wol -H "$AUTH"
```

## Android app

### Build

```sh
cd android
docker compose up --build apk        # → android/dist/polex-debug.apk

# ...or use the helper script (docker, or local gradle as fallback/choice):
#   ./scripts/build-apk.sh             # debug APK (docker)
#   ./scripts/build-apk.sh release     # release APK (signed with the stable release key) (docker)
#   ./scripts/build-apk.sh local debug # local gradle, no docker

# ...or manually:
gradle wrapper --gradle-version 8.7  # one-time, if no wrapper present
./gradlew assembleDebug
```

Then install on a phone:

```sh
adb install android/dist/polex-debug.apk
```

### Configure

1. Run the backend on your PC (set credentials in `backend/.env` first — see
   above; the app will ask for the same username/password on first launch).
2. Launch the app and **sign in** on the login screen. On a physical device
   the backend URL is usually wrong (the default is the emulator's host
   loopback `http://10.0.2.2:8080`) — expand **Backend URL…** on the login
   screen and enter your PC's LAN IP, e.g. `http://192.168.1.5:8080`
   (plain HTTP on the LAN is intentional — `usesCleartextTraffic=true`).
   The URL can also be changed later in **Settings → Backend**.
3. Add your servers in **Settings → Servers** (name, IP, MAC, check port);
   each can be edited or deleted from the same screen. The MAC is what the
   power button uses to wake the server (when it is offline); leave it empty
   to list a server without WOL. Toggle
   **Use ping (ICMP)** to check a server with an ICMP echo instead of a TCP
   port connect (the check port is then ignored) — handy for devices that
   don't expose a known open port. The **SSH user** / **SSH key path** /
   **SSH password** fields (all optional) let you power the server off over
   SSH: set the user plus a key path and/or a password, with a key file on
   the machine running the backend (the key is tried first; a rejected or
   broken key falls back to the password when one is set), and the server's
   **power** button is active
   for the power-off direction. The **Power off command** field (optional)
   sets the exact command run over SSH when powering the server off; leave
   it empty for the default `sudo systemctl poweroff` (it only applies when
   the SSH power-off is enabled). Drag the ⋮ handle to **reorder** the list
   (persisted via `POST /api/servers/reorder`).
4. On the dashboard, **tap a server** to open its detail page: live status
   (online/latency/last checked/last wake/last shutdown), the configured
   settings (incl. the SSH user/key/password and the power off command), and the same single **power** button
   (stroke power icon, green = online, red = offline; online → power off
   over SSH, offline → wake); system back returns to the dashboard.

### Widget

Long-press the home screen → Widgets → **PoleX** → drag it onto the home
screen. It is offered at 1×1 (default) and 2×1 (2 wide, 1 tall) on every
launcher, plus 1×2 and 2×2 on launchers with a row pitch under 80dp (e.g.
the Samsung S26 Ultra's One UI launcher — drag/resize it vertically
there): a colored
`N/M UP` hero with the data-freshness
time under it ("updated 14:32"), then a grid of servers
(green/red dot + name; offline servers shown in red — the grid lists ALL
of its servers, there is no `+N more` truncation). Server names are shown in full — no ellipsis truncation:
each cell's font scales from 10sp toward 6sp so the name fits the cell
(pinned to the tightest ≈89dp 1×1 width), and a name that still overruns
wraps to as many lines as it needs, growing its row (the line count is
the name's REAL wrapped count at the rendered font size — measured
word-wrap at the cell's width budget, system font scale included — and
the font steps down toward 6sp while it exceeds two lines, so a name
renders in full: every measured line is priced into the row height at
the rendered size; only a name that still exceeds two lines at 6sp keeps
its full line count, the row prices it and the fit rules carry the
space). The widget's declared minimum width is 40dp — the AOSP-safe
floor that lets launchers with a ≥40dp picker column pitch offer the
1-column (1×1) tile (the Pixel 7 Pro's picker pitch is in [40, 80) dp);
a placed widget is always at least one home-grid column wide (≈94 dp on
the Pixel), where the content fits. The declared height floor is the same
40dp, so the offered row range is one row on tall-row launchers (pitch
≥80dp: the Pixel ≈116dp, the A52 ≈89dp — 1×1 + 2×1 only) and 1-2 rows on
short-row launchers (pitch <80dp, e.g. the Samsung S26 Ultra's One UI
launcher, where the old 80dp floor made the picker offer only a 1×2 tile —
now 1×1, 2×1, 1×2 and 2×2 are all placeable); on such short rows the
widget renders compact, dropping the secondary "updated HH:mm" line when
the row can't hold the full layout (the budget is the tightest of the
candidate allocations the launcher reports, read from the stable widget
options (API 31+); a report below the 40dp declared height floor is
implausible — a launcher can't allocate a widget below its declared
minimum — so it, like a missing report, falls back to the 89dp default:
that budget holds the 2-column shape's full layout — the six-server
live-inventory worst case, 84dp — unchanged; the default 1-column shape
is taller (six servers = six rows: 108dp full / 98dp compact at
uniform row heights), so on 89dp-class hosts it renders compact and
the launcher clips the 9dp bottom excess at six uniform rows (a
wrapped row brings the clip to five; the ≈116dp Pixel-class cell holds
the 98dp uniform render whole)). The grid rows are never dropped: the full list
renders at every legal allocation, and a host allocation physically
too short for it is clipped at the bottom by the launcher (the 40dp
declared height floor always keeps the hero and at least one server row
visible — the 4dp top padding + 18dp hero + one 12dp row = 34dp). **What it shows is configurable in
Settings → Widget**: the grid layout (one column = one row per server,
the default, or two columns = dot + name pairs) and which servers to show
(multi-select over the server list, default all; removed servers are
dropped from the selection silently). A change re-renders the widget
immediately. **Tapping it opens the
app**. It refreshes roughly every 15 minutes in the background (a
self-rescheduling inexact alarm + a WorkManager job, because the system
can defer WorkManager's periodic work) and on every app status refresh
(15 s while the app is open).

## Flow

```
 Android app ──POST /api/login──▶  backend (issues bearer token; creds from .env)
     │                              │
     │ all other calls carry        │ polls servers every CHECK_INTERVAL
     │ `Authorization: Bearer` ───▶ │ TCP/ping check per server
     ▼                              ▼
 Android app ◀─GET /api/status────  backend ──UDP magic packet──▶  server NIC
        (config POST/PUT/DELETE /api/servers, reorder POST /api/servers/reorder,
         power toggle: wake POST /api/servers/:id/wol (offline),
         power off POST /api/servers/:id/shutdown (online, SSH))
```
