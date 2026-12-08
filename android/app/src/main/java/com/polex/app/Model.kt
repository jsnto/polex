package com.polex.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** One server status row as returned by GET /api/status. */
data class SrvStatus(
    val id: Int,
    val name: String,
    val ip: String,
    val mac: String,
    val port: Int,
    val check: String,   // "tcp" (default) or "ping"
    val sshUser: String,   // SSH power-off (with sshKeyPath and/or a password); user alone = off
    val sshKeyPath: String, // path to the private key on the backend host
    val hasPassword: Boolean = false, // masked presence indicator (API contract 2+): a password is stored; the status carries no value
    val sshPassword: String, // pre-contract-2 backends echo the value here; contract-2+ backends send "" (hasPassword is the truth)
    val poweroffCommand: String = "", // command run over SSH on power off; empty = backend default (sudo systemctl poweroff)
    val online: Boolean,
    val latencyMs: Long,
    val lastChecked: String,
    val lastWolAt: String,
    val lastShutdownAt: String,
)

fun parseStatusArray(body: String): List<SrvStatus> {
    val arr = JSONArray(body)
    return (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        SrvStatus(
            id = o.optInt("id"),
            name = o.optString("name"),
            ip = o.optString("ip"),
            mac = o.optString("mac"),
            port = o.optInt("port"),
            check = o.optString("check", "tcp"),
            sshUser = o.optString("sshUser"),
            sshKeyPath = o.optString("sshKeyPath"),
            hasPassword = o.optBoolean("hasPassword"),
            sshPassword = o.optString("sshPassword"),
            poweroffCommand = o.optString("poweroffCommand"),
            online = o.optBoolean("online"),
            latencyMs = o.optLong("latencyMs"),
            lastChecked = o.optString("lastChecked"),
            lastWolAt = o.optString("lastWolAt"),
            lastShutdownAt = o.optString("lastShutdownAt"),
        )
    }
}

/** Parsed server entry as returned by GET /api/servers. */
data class SrvEntry(
    val id: Int,
    val name: String,
    val ip: String,
    val mac: String,
    val port: Int,
    val check: String,   // "tcp" (default) or "ping"
    val sshUser: String = "",
    val sshKeyPath: String = "",
    val sshPassword: String = "",
    val poweroffCommand: String = "", // command run over SSH on power off; empty = backend default
)

fun parseServerArray(body: String): List<SrvEntry> {
    val arr = JSONArray(body)
    return (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        SrvEntry(
            id = o.optInt("id"),
            name = o.optString("name"),
            ip = o.optString("ip"),
            mac = o.optString("mac"),
            port = o.optInt("port"),
            check = o.optString("check", "tcp"),
            sshUser = o.optString("sshUser"),
            sshKeyPath = o.optString("sshKeyPath"),
            sshPassword = o.optString("sshPassword"),
            poweroffCommand = o.optString("poweroffCommand"),
        )
    }
}

/** True when SSH power-off is usable for this server (mirrors the backend's
 *  `sshConfigured`: the user plus at least one credential — key path and/or
 *  password — like an empty MAC disables WOL). The password is read from the
 *  masked [SrvStatus.hasPassword] indicator on API-contract-2+ backends
 *  (GET /api/status no longer carries the value); [SrvStatus.sshPassword] is
 *  the fallback for backends that still echo it (contract 1). */
fun SrvStatus.sshConfigured(): Boolean =
    sshUser.isNotEmpty() && (sshKeyPath.isNotEmpty() || hasPassword || sshPassword.isNotEmpty())

fun serverToJson(
    name: String,
    ip: String,
    mac: String,
    port: Int,
    check: String,
    sshUser: String = "",
    sshKeyPath: String = "",
    sshPassword: String = "",
    poweroffCommand: String = "",
): String {
    val o = JSONObject()
    o.put("name", name)
    o.put("ip", ip)
    o.put("mac", mac)
    o.put("port", port)
    o.put("check", check)
    o.put("sshUser", sshUser)
    o.put("sshKeyPath", sshKeyPath)
    o.put("sshPassword", sshPassword)
    o.put("poweroffCommand", poweroffCommand)
    return o.toString()
}

/** The command the backend runs over SSH when a server's poweroffCommand is empty. */
const val DEFAULT_POWEROFF_COMMAND = "sudo systemctl poweroff"

/** The exact command the backend sends over SSH for this server: the per-server
 *  [SrvStatus.poweroffCommand] override when set, the default when it is empty. */
fun SrvStatus.effectivePoweroffCommand(): String =
    if (poweroffCommand.isNotEmpty()) poweroffCommand else DEFAULT_POWEROFF_COMMAND

/** Body for POST /api/servers/reorder: {"order": [id, id, ...]}. */
fun reorderJson(ids: List<Int>): String {
    val o = JSONObject()
    val arr = JSONArray()
    ids.forEach { arr.put(it) }
    o.put("order", arr)
    return o.toString()
}

/** `true` if a WOL response body looks like `{"ok": true}`. */
fun parseOk(body: String): Boolean =
    try {
        JSONObject(body).optBoolean("ok", false)
    } catch (_: Exception) {
        false
    }

/** Pulls a human-readable error out of a backend response body — the `error`
 *  field of error responses, or the `message` field WOL/shutdown failures
 *  carry (`{"ok":false,"message":...}`) — falling back to the raw body when
 *  it is not JSON or carries neither. Keeps UI strings plain text: raw JSON
 *  in a message string broke accessibility text on device (the node rendered
 *  but reported an empty label). */
fun friendlyError(body: String): String =
    try {
        val o = JSONObject(body)
        o.optString("error").ifEmpty { o.optString("message") }.ifEmpty { body }
    } catch (_: Exception) {
        body
    }

/** Parses an RFC3339 UTC timestamp to epoch millis (null if unparseable, e.g. "never"). */
fun parseEpoch(rfc3339: String): Long? =
    try {
        Instant.parse(rfc3339).toEpochMilli()
    } catch (_: Exception) {
        null
    }

/** Human-friendly age ("42s ago", "5m ago") of a timestamp, or the raw string if unparseable. */
fun relativeTime(rfc3339: String): String {
    val ms = parseEpoch(rfc3339) ?: return if (rfc3339.isEmpty()) "never" else rfc3339
    return relativeTime(ms)
}

/** Human-friendly age ("42s ago", "5m ago") of an epoch-millis timestamp. */
fun relativeTime(epochMillis: Long): String {
    val secs = ((System.currentTimeMillis() - epochMillis) / 1000).coerceAtLeast(0)
    return when {
        secs < 5 -> "just now"
        secs < 60 -> "${secs}s ago"
        secs < 3600 -> "${secs / 60}m ago"
        secs < 86400 -> "${secs / 3600}h ago"
        else -> "${secs / 86400}d ago"
    }
}

/**
 * The backend's build stamp + API contract version, as reported by
 * GET /api/version:
 *
 *     {"build": {"sha": "\u003cgit sha\u003e", "date": "\u003cUTC ISO-8601\u003e"}, "contract": 1}
 *
 * Every part is individually nullable in the parse: a backend that
 * predates the stamp (the old `{"version": "\u003csemver\u003e"}` shape) answers
 * 200 with a JSON object but none of these fields, so it parses to an
 * all-null build — "reachable, but unknown build" (the settings footer
 * renders that as "unknown", distinct from "unreachable" — a failed
 * fetch). See `parseBackendBuild` and `backend/version.go` (the contract
 * bump rule).
 */
data class BackendBuild(
    val sha: String?,
    val date: String?,
    val contract: Int?,
)

/**
 * Parses a GET /api/version body into a [BackendBuild]. Tolerant: missing
 * `build`/`sha`/`date`/`contract` parts become null (a legacy backend that
 * still answers the old `{"version": "\u003csemver\u003e"}` shape parses to an
 * all-null build). A non-numeric `contract` counts as absent. Returns null
 * when the body is not a JSON object at all (an unusable response — the
 * caller treats that like "unknown").
 */
fun parseBackendBuild(body: String): BackendBuild? = runCatching {
    val root = JSONObject(body)
    val build = root.optJSONObject("build")
    BackendBuild(
        sha = build?.optString("sha")?.takeIf { it.isNotBlank() },
        date = build?.optString("date")?.takeIf { it.isNotBlank() },
        contract = when (val v = root.opt("contract")) {
            null -> null
            is Number -> v.toInt()
            is String -> v.toIntOrNull()
            else -> null
        },
    )
}.getOrNull()
