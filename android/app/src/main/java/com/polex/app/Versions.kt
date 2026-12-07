package com.polex.app

/**
 * Numeric comparison of simple dotted version strings ("1.0", "1.10", "2.0.1").
 * Segments compare as integers (so "1.10" > "1.9"); the shorter string is
 * zero-padded, and non-numeric segments count as 0. Returns negative/zero/
 * positive like [compareBy].
 *
 * Used for the app's own self-update check (release tags vs. the running
 * version — see UpdateCheck.kt). It is NOT used to compare the app to the
 * backend anymore: the backend has no semver of its own (it reports a build
 * stamp + an API contract version — see below and backend/version.go).
 */
fun compareVersions(a: String, b: String): Int {
    val pa = a.trim().split('.')
    val pb = b.trim().split('.')
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val x = pa.getOrNull(i)?.trim()?.toIntOrNull() ?: 0
        val y = pb.getOrNull(i)?.trim()?.toIntOrNull() ?: 0
        if (x != y) return x - y
    }
    return 0
}

/**
 * The minimum backend API contract version this app requires (the
 * `contract` field of GET /api/version, which started at 1). The backend
 * bumps its contract only when a change affects the app (new/changed
 * endpoints, or response fields the app reads) — see the bump rule in
 * backend/version.go. This is the app's contract floor, NOT the app's
 * release version (that is `BuildConfig.VERSION_NAME`, a separate app-only
 * semver the app no longer compares to anything on the backend).
 */
const val REQUIRED_API_CONTRACT = 1

/**
 * Whether the backend's API contract version is below [minimum] — the only
 * version relationship that makes the settings footer warn. null
 * (unreachable backend, a legacy response without the field, or a
 * non-numeric value) is "unknown", NOT a gap: a connection failure is not
 * a contract gap, and a pre-stamp backend is assumed to still speak the
 * current contract.
 */
fun contractBelowMinimum(backendContract: Int?, minimum: Int = REQUIRED_API_CONTRACT): Boolean =
    backendContract != null && backendContract < minimum

/**
 * One-line settings-screen warning for a contract gap (null = none): shown
 * only when the backend reports a contract BELOW the app's required
 * minimum.
 */
fun contractGapWarning(backendContract: Int?, minimum: Int = REQUIRED_API_CONTRACT): String? =
    if (contractBelowMinimum(backendContract, minimum)) {
        "Backend is on API contract v$backendContract, but this app needs v$minimum or newer. Update the backend."
    } else {
        null
    }

/**
 * The settings footer's one-line rendering of the backend build stamp:
 * the short commit SHA (first 7 chars — git's oneline convention; the
 * backend sends the full SHA) plus the build date, " · "-joined. A partial
 * stamp shows the part that is there; a fully missing stamp (both null or
 * blank) returns null so the footer can fall back to its
 * "unreachable"/"unknown" copy.
 */
fun backendBuildLabel(sha: String?, date: String?): String? {
    val s = sha?.trim()?.takeIf { it.isNotEmpty() }
    val d = date?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        s == null && d == null -> null
        s == null -> d
        d == null -> s.take(7)
        else -> "${s.take(7)} · $d"
    }
}
