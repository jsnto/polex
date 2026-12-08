package main

import "github.com/gin-gonic/gin"

// Contract is the API contract version the backend exposes on
// GET /api/version (field "contract"). It is NOT a backend release
// version — the old manually-synced `Version` semver constant is retired;
// which build a backend is running is identified by the build stamp below
// (commit SHA + build date), not by a version number. The app keeps its
// own semver separately (its release tags + the in-app Update flow).
//
// Bump rule (replaces the old "keep in sync with the app's versionName"
// note): bump this by 1 ONLY when a backend change affects the app — a
// new or changed endpoint, or a changed response field the app reads.
// Internal-only changes (health checks, WOL, config storage, logging)
// never bump it. The app keeps its own required minimum (app constant
// REQUIRED_API_CONTRACT, starts at 1) and warns only when the backend
// reports a contract BELOW that minimum — never the other way around.
const Contract = 2

// Build stamp: which commit the backend was built from, and when. Injected
// at build time with linker flags (see the Dockerfile and
// scripts/start-backend.sh, which pass the commit SHA + build date):
//
//	go build -ldflags "-X main.buildSha=<sha> -X main.buildDate=<date>"
//
// When the flags are unset (a plain `go run`, `go test`, or a build that
// did not pass them) the fallbacks below are reported instead. They must
// read as "not a real build", never as a version.
var (
	buildSha  = "dev"
	buildDate = "unspecified"
)

// GET /api/version → the build stamp plus the API contract version:
//
//	{"build": {"sha": buildSha, "date": buildDate}, "contract": Contract}
//
// The endpoint itself is stable (path, method, bearer auth, 200 on
// success); the response shape changed once, when the semver `version`
// field was replaced by the stamp + contract. The last app release that
// read the old field (v1.5, Api.getBackendVersion) fetches it with
// org.json's optString, which yields "" for the now-absent field, so it
// degrades to its neutral unknown-version state — settings footer shows
// "unreachable", no crash, no spurious mismatch warning — until it
// self-updates to v1.6, which reads `build` + `contract`.
//
// Contract history: 1 → 2 when GET /api/status stopped echoing the stored
// sshPassword value — the status shape now carries only the masked
// hasPassword presence indicator (contract-1 backends still echo the
// value; the app parses both).
func (s *state) version(c *gin.Context) {
	c.JSON(200, gin.H{
		"build": gin.H{
			"sha":  buildSha,
			"date": buildDate,
		},
		"contract": Contract,
	})
}
