# Release notes

The public GitHub release for a tag is published from its entry below (the
entry is the release body). The app's **Settings → Update** pane installs
the newest release's `polex-release.apk` asset.

## v1.8

The home-screen widget now lists **ALL of your servers** — the `+N more`
truncation line is gone: the grid renders the full list in both column
layouts, and a launcher cell physically too short for the list clips the
bottom of the render (the `N/M UP` hero and the earliest servers stay
visible) instead of hiding servers behind a count. When a cell is too
short for the full layout, the widget now drops only the secondary
`updated HH:mm` freshness line — server rows are never dropped.

The widget's **two-column display option now defaults to OFF**: a fresh
install renders one column (one row per server); the two-column dot +
name pairs stay one toggle away in Settings → Widget, and an existing
explicit choice is kept as-is. The launcher-picker widget preview was
repinned to the new default one-column look.

Version 1.8 (versionCode 7).

## v1.7

The **Settings → Update** pane now catches a signing-key conflict *before*
handing the downloaded APK to the platform installer. It reads the release
APK's v2-signature key and compares it to the installed app's key; when
they differ it no longer launches an installer that Android is guaranteed
to refuse — it says so plainly: the release is signed with a different
key, so uninstall PoleX and install the new APK from the
[release page](https://github.com/jsnto/polex/releases). Previously this
situation surfaced as the platform's unhelpful "App not installed /
Package conflicts with existing package" rejection (reported on a device
still on the debug-signed v1.4, where the v1.6 release's permanent key
could never update in place). The post-rejection message for the same
platform failure remains as the backstop.

**If your installed PoleX predates v1.5** (the debug-signed v1.3/v1.4
builds), in-place updates to any newer release are impossible — those
builds' keys were per-build and are gone. **Uninstall PoleX and install
this APK fresh** (clean install): the server list and its settings live
on the backend, so nothing there is lost — the fresh install only needs
the backend URL re-entered (and the widget display options re-set, if
you had changed them). From v1.5 on every release is signed by the
one permanent key and updates in place.

Version 1.7 (versionCode 6) — the first release carrying the version bump
made on the main branch after v1.6. Also includes the post-v1.6 fix to the
SSH power-off credentials: `GET /api/status` no longer echoes a server's
stored SSH password (it carries a masked `hasPassword` presence indicator
instead), and the app's status parse understands both shapes.

## v1.6

The settings screen now shows the backend's **build** instead of a parallel
backend version number. The backend no longer carries a manually synced
version constant: `GET /api/version` reports a build stamp (commit SHA +
build date, injected at build time — `"dev"` / `"unspecified"` when unset)
plus an **API contract version** (started at 1; the backend bumps it only
when a change affects the app — new/changed endpoints or response fields the
app reads). The app keeps its own semver (release tags + the Update flow are
unchanged): the settings footer shows the backend build (short sha + build
date) beside the app version and warns only when the backend's contract is
below the app's required minimum. Version bump 1.5 → 1.6 (versionCode 5).

## v1.5

**Stable release signing — one-time device cutover required.**

v1.3 and v1.4 were each signed with a *different* debug key (the release
build signed with the debug keystore, and the Docker build regenerated a
fresh one per build). Android will not install an update signed by a
different key than the installed app (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`),
so **devices running v1.3 or v1.4 cannot update in place to v1.5.**

**One-time cutover:** on any phone/tablet with the old polex build
installed, **uninstall polex, then install this v1.5 APK** (clean install).
Nothing is lost: the server list and its settings live on the backend, not
in the app — the app signs in and re-fetches them.

From v1.5 on, every `polex-release.apk` is signed by ONE permanent release
key (kept outside the repo, on the build host, and mounted into the
containerized build — see "Release signing" in `android/AGENTS.md`), so
future releases update in place as normal.

Also: version bump 1.4 → 1.5 (versionCode 4) so the first stable-signed
release is the newest published one.

## v1.4

version-bump release (v1.3 code) providing the in-app update target for
on-device verification of the Settings > Update flow. Release APK.

## v1.3

in-app Settings > Update: checks the latest GitHub release, downloads the
newest APK with progress, and installs it. Version bump v1.2 → v1.3.

## v1.2

Initial public release.
