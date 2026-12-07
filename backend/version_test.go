package main

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/gin-gonic/gin"
)

// versionResponse serves GET /api/version on a fresh router and returns
// the status code + body.
func versionResponse(t *testing.T) (int, string) {
	t.Helper()
	gin.SetMode(gin.TestMode)
	r := gin.New()
	st := &state{}
	r.GET("/api/version", st.version)

	w := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/version", nil)
	r.ServeHTTP(w, req)
	return w.Code, w.Body.String()
}

// Unset stamp (no ldflags -X at build time): the fallbacks must read as
// not-a-real-build, and the contract version is still reported.
func TestVersionEndpointDefaultsReadAsNotABuild(t *testing.T) {
	code, body := versionResponse(t)
	if code != http.StatusOK {
		t.Fatalf("status = %d, want %d (body %s)", code, http.StatusOK, body)
	}
	want := `{"build":{"date":"unspecified","sha":"dev"},"contract":` + fmt.Sprint(Contract) + `}`
	if body != want {
		t.Fatalf("body = %s, want %s", body, want)
	}
}

// Injected stamp (as ldflags -X does at build time): the exact sha + date
// plus the contract version, and the old semver `version` field is gone.
func TestVersionEndpointReportsTheBuildStamp(t *testing.T) {
	buildSha, buildDate = "949685f0a1b2c3d4e5f60718293a4b5c6d7e8f90", "2026-01-15T12:34:56Z"
	defer func() { buildSha, buildDate = "dev", "unspecified" }()

	code, body := versionResponse(t)
	if code != http.StatusOK {
		t.Fatalf("status = %d, want %d (body %s)", code, http.StatusOK, body)
	}
	want := `{"build":{"date":"2026-01-15T12:34:56Z","sha":"949685f0a1b2c3d4e5f60718293a4b5c6d7e8f90"},"contract":` + fmt.Sprint(Contract) + `}`
	if body != want {
		t.Fatalf("body = %s, want %s", body, want)
	}
}
