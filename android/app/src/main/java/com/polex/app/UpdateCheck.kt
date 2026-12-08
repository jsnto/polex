package com.polex.app

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import org.json.JSONArray
import org.json.JSONObject

/**
 * The app's self-update support (pure, JVM-testable, no network, no
 * Android): how a GitHub release tag normalizes to a version, how that
 * compares (numerically) to the running build, and how the public
 * `/releases/latest` response is parsed into the two facts the settings
 * "Update" area needs (the release's tag and the APK asset to download).
 *
 * The app is sideloaded as an APK (there is no store), so "update to
 * latest" means fetching the newest public release of the `jsnto/polex`
 * repository and installing its APK asset. The version ordering is shared
 * with the app-vs-backend version check ([compareVersions] in Versions.kt —
 * numeric per dot-separated component, never a string compare); the
 * network + download + install plumbing lives in [UpdateManager].
 */

/**
 * Strips a release tag's leading version marker: `"v1.3"` -> `"1.3"`,
 * `"V1.3"` -> `"1.3"`, `"1.3"` -> `"1.3"` (a tag with no marker is its own
 * version). Surrounding whitespace is trimmed.
 */
fun releaseVersion(tag: String): String {
    val trimmed = tag.trim()
    return if (trimmed.startsWith("v", ignoreCase = true)) trimmed.drop(1) else trimmed
}

/**
 * Whether the release [tag] (its version per [releaseVersion]) is STRICTLY
 * newer than [currentVersion] — numeric per-component via [compareVersions],
 * so `"v1.10" > "1.9"`. Equal (the running build IS the latest) or older is
 * not an update, so the update button stays disabled.
 */
fun releaseIsNewer(tag: String, currentVersion: String): Boolean =
    compareVersions(releaseVersion(tag), currentVersion) > 0

/** One asset of a GitHub release: its file name and the url to download it from. */
data class ReleaseAsset(val name: String, val downloadUrl: String)

/** The GitHub `/releases/latest` response narrowed to what the app uses: the release's tag and its assets. */
data class LatestRelease(val tagName: String, val assets: List<ReleaseAsset>)

/**
 * Parses a GitHub `/releases/latest` response body into a [LatestRelease].
 * The body is the shape GitHub returns (a `tag_name` string and an
 * `assets` array of objects carrying, among other fields, `name` and
 * `browser_download_url`); the other fields are ignored, and a response
 * with no `assets` field at all reads as an empty list. Throws on a body
 * that is not a release object (no `tag_name`) or an asset missing its
 * `name`/`browser_download_url` (the caller turns that into a plain
 * "couldn't check" message).
 */
fun parseLatestRelease(json: String): LatestRelease {
    val o = JSONObject(json)
    val tagName = o.getString("tag_name")
    val assets = mutableListOf<ReleaseAsset>()
    val arr = o.optJSONArray("assets") ?: JSONArray()
    for (i in 0 until arr.length()) {
        val a = arr.getJSONObject(i)
        assets += ReleaseAsset(a.getString("name"), a.getString("browser_download_url"))
    }
    return LatestRelease(tagName, assets)
}

/**
 * Picks the asset to install: the first asset whose name ends in `.apk`
 * (case-insensitive). The file name is NOT hard-coded — a release with a
 * differently named APK still installs. `null` when the release carries no
 * `.apk` asset (the caller reports "no APK to install").
 */
fun pickApkAsset(release: LatestRelease): ReleaseAsset? =
    release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }

/**
 * `android.provider.Settings.ACTION_MANAGE_APP_INSTALL_SETTINGS` (API 30+):
 * the per-app "install unknown apps" settings page. The pruned compile stub
 * omits that `Settings` constant, so the literal value the platform uses.
 */
const val INSTALL_SETTINGS_ACTION_MODERN = "android.settings.MANAGE_APP_INSTALL_SETTINGS"

/**
 * `android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` (API 23+,
 * legacy): the "install unknown apps" settings action. With a `package:`
 * data uri it opens the same per-app page on newer builds. The pruned
 * compile stub omits that `Settings` constant, so the literal value the
 * platform uses.
 */
const val INSTALL_SETTINGS_ACTION_LEGACY = "android.settings.MANAGE_UNKNOWN_APP_SOURCES"

/**
 * The "install unknown apps" settings action to open, chosen from the two
 * actions the platform offers by which of them actually RESOLVE on this
 * device (the caller's resolver check against the package manager): the
 * modern per-app action when it resolves, the legacy action when it does
 * not (some newer builds have no target activity for the modern action —
 * the Pixel 7 Pro round logged `unable to resolve Intent` for it while the
 * legacy action opened the same page), and `null` when neither resolves
 * (the caller must then explain the requirement in a plain message instead
 * of launching a dead intent).
 */
fun pickInstallSettingsAction(modernResolves: Boolean, legacyResolves: Boolean): String? =
    when {
        modernResolves -> INSTALL_SETTINGS_ACTION_MODERN
        legacyResolves -> INSTALL_SETTINGS_ACTION_LEGACY
        else -> null
    }

/**
 * Maps the platform installer's rejection onto plain user-facing copy:
 * names the concrete platform failure ([rawFailure] — the installer result's
 * `EXTRA_FAILED_REQUEST` extra, e.g. `INSTALL_FAILED_UPDATE_INCOMPATIBLE`)
 * and says what to do about it. The remedies name only the actions that are
 * live from the error state the rejection settles into — the pane's "Check
 * for latest version" -> "Update to latest" -> "Install now" path ("Install
 * now" going live once the re-download lands ReadyToInstall); the
 * signature-mismatch remedy instead points at the release page, because the
 * staged APK sits in the app's private storage and dies with the uninstall
 * it asks for. An unknown or missing failure still says the install was
 * rejected (and how to retry) — a rejection is never silently swallowed.
 */
fun installFailureMessage(rawFailure: String?): String {
    val code = rawFailure?.trim()?.ifEmpty { null }
    return when (code) {
        "INSTALL_FAILED_UPDATE_INCOMPATIBLE" ->
            "Android rejected the install (INSTALL_FAILED_UPDATE_INCOMPATIBLE): this APK is " +
                "signed with a different key than the PoleX that is installed. Uninstall PoleX, " +
                "then download the new APK from the release page " +
                "(https://github.com/jsnto/polex/releases) and install it."
        "INSTALL_FAILED_USER_RESTRICTED" ->
            "Android rejected the install (INSTALL_FAILED_USER_RESTRICTED): the phone's " +
                "settings block installs from this app. Allow \"Install unknown apps\" for " +
                "PoleX, then tap Check for latest version, Update to latest, and Install now."
        "INSTALL_FAILED_NO_STORAGE",
        "INSTALL_FAILED_INSUFFICIENT_STORAGE",
        ->
            "Android rejected the install: the phone has no storage left. Free up space, then " +
                "tap Check for latest version, Update to latest, and Install now."
        "INSTALL_PARSE_FAILED_NO_CERTIFICATES",
        "INSTALL_PARSE_FAILED_NO_CERT",
        ->
            "Android rejected the install: the downloaded APK is damaged or not signed. Tap " +
                "Check for latest version, then Update to latest to download it again, and " +
                "Install now."
        else ->
            "Android rejected the install" + (code?.let { " ($it)" } ?: "") +
                ". Tap Check for latest version, then Update to latest and Install now to try again."
    }
}

// ====================================================================
// The release APK's signing identity (pure JVM, no Android):
// the SHA-256 of the v2-signature signer certificate read from the
// APK's bytes, and the conflict decision the install action makes
// against the running app's own key before handing the APK to the
// platform installer.
//
// Why: a release signed with a DIFFERENT key than the installed app
// cannot update it in place - the platform installer rejects it with
// the unhelpful "App not installed / Package conflicts with existing
// package" screen (the captain's v1.4-debug-key -> v1.6-permanent-key
// report). The pre-check (UpdateManager) reads both identities and says
// so up front, with the uninstall + re-download remedy, instead of
// launching an installer that is guaranteed to fail.
// ====================================================================

// The APK Signing Block (the modern layout: an 8-byte size field, the
// pair content, an 8-byte size field, and the 16-byte magic
// "APK Sig Block 42" - the whole thing sits immediately before the
// zip central directory; the layout verified byte-for-byte against the
// released polex APKs v1.4..v1.6 with AOSP apksigner). The v2 block id
// and the magic (little-endian u64s) below are the AOSP constants.
private const val V2_BLOCK_ID = 0x7109871AL
private const val SIGNING_BLOCK_MAGIC_1 = 0x20676953_204B5041L // "APK Sig "
private const val SIGNING_BLOCK_MAGIC_2 = 0x3234206B_636F6C42L // "Block 42"
private const val MAX_SIGNING_BLOCK_SIZE = 0x7FFFFFF7L
private const val MIN_SIGNER_CERT_LEN = 100
private const val MAX_SIGNER_CERT_LEN = 65536

/**
 * The SHA-256 (lowercase hex) of the APK's v2-signature signer
 * certificate - or `null` whenever it cannot be determined (no modern
 * signing block, no v2 pair, a malformed pair or certificate field, or
 * a certificate that does not parse as X.509). `null` means "unknown":
 * the caller defers the signing decision to the platform installer.
 *
 * The v2 data layout is the AGP 8.5 one (verified against the released
 * polex APKs): after the fixed-size digest/attribute fields at offsets
 * +0..+59, the certificates field is a `[u32 field size][u32 cert
 * length][cert bytes]` triple at +60/+64/+68, with the primary signer
 * certificate first. Every assumption is sanity-checked; a miss at any
 * check yields `null`, never a wrong fingerprint.
 */
fun apkSignerFingerprint(apk: ByteArray): String? =
    runCatching { fingerprintFromSigningBlock(apk) }.getOrNull()

private fun fingerprintFromSigningBlock(apk: ByteArray): String? {
    val cdOffset = eocdCentralDirOffset(apk) ?: return null
    if (cdOffset < 24 + 8) return null // the 24-byte footer + the 8-byte block header
    val size = u64le(apk, cdOffset - 24)
    if (u64le(apk, cdOffset - 16) != SIGNING_BLOCK_MAGIC_1 ||
        u64le(apk, cdOffset - 8) != SIGNING_BLOCK_MAGIC_2
    ) return null // legacy layout: no modern signing block at all
    if (size !in 8L..MAX_SIGNING_BLOCK_SIZE) return null
    val blockStart = cdOffset - size.toInt() - 8
    if (blockStart < 0) return null
    if (u64le(apk, blockStart) != size) return null
    // The pair content is [blockStart + 8, blockStart + size - 16);
    // each pair is [u64 pair size][u32 block id][pair bytes]. (The offsets
    // stay Long - the size field is a u64 - and narrow to Int only at the
    // array access, where they are range-checked against the file.)
    var pos = (blockStart + 8).toLong()
    val contentEnd = (blockStart + size.toInt() - 16).toLong()
    while (pos + 12 <= contentEnd) {
        val pairSize = u64le(apk, pos.toInt())
        if (pairSize !in 4L..MAX_SIGNING_BLOCK_SIZE || pos + pairSize > contentEnd) return null
        if (u32le(apk, (pos + 8).toInt()) == V2_BLOCK_ID) {
            // A malformed pair ends the scan as an error (the AOSP verifier
            // treats it the same way), not as "keep looking".
            return v2SignerFingerprint(apk, (pos + 12).toInt())
        }
        pos += pairSize
    }
    return null // no v2 pair
}

/** The AGP 8.5 v2 data layout: the signer cert triple at +60/+64/+68. */
private fun v2SignerFingerprint(apk: ByteArray, dataStart: Int): String? {
    val fieldSize = u32le(apk, dataStart + 60)
    val certLen = u32le(apk, dataStart + 64)
    if (fieldSize != certLen + 4L) return null // inconsistent field
    if (certLen !in MIN_SIGNER_CERT_LEN..MAX_SIGNER_CERT_LEN) return null
    val certStart = dataStart + 68
    if (certStart + certLen > apk.size) return null
    val x509 = runCatching {
        CertificateFactory.getInstance("X.509")
            .generateCertificate(
                ByteArrayInputStream(apk.copyOfRange(certStart, certStart + certLen.toInt())),
            ) as X509Certificate
    }.getOrNull() ?: return null
    return sha256Hex(x509.encoded)
}

/**
 * The signature-conflict decision (the pure part of the install
 * pre-check): the platform refuses the in-place update if and only if
 * BOTH keys are known and they differ. Any `null` (unknown) defers to
 * the platform installer - a false conflict would block a working
 * update, so the check errs on the side of "not a conflict".
 */
fun signaturesConflict(installedSignerSha256: String?, apkSignerSha256: String?): Boolean =
    installedSignerSha256 != null && apkSignerSha256 != null &&
        installedSignerSha256 != apkSignerSha256

/**
 * The plain, honest pre-install conflict copy: the release is signed with
 * a different key than the installed app, so say what that means and give
 * the one remedy (uninstall + install the new APK fresh). Unlike a
 * platform rejection this is said BEFORE the installer is launched - the
 * APK was never handed to it.
 */
fun signerConflictMessage(): String =
    "This release is signed with a different key than the installed PoleX, " +
        "so it cannot update it in place. Uninstall PoleX, then download this " +
        "version from the release page (https://github.com/jsnto/polex/releases) " +
        "and install it."

/** The central-directory offset from the EOCD (end-of-central-directory). */
private fun eocdCentralDirOffset(apk: ByteArray): Int? {
    // The EOCD sits within the last 65557 bytes (22-byte record + up to a
    // 64 KiB comment); scan backwards for its signature.
    val start = (apk.size - 22 - 0xFFFF).coerceAtLeast(0)
    for (i in (apk.size - 22 downTo start)) {
        if (apk[i] == 0x50.toByte() && apk[i + 1] == 0x4B.toByte() &&
            apk[i + 2] == 0x05.toByte() && apk[i + 3] == 0x06.toByte()
        ) {
            // The comment length is the u16 at i+20/i+21 (the EOCD record
            // is exactly 22 bytes; the comment, if any, follows it).
            val commentLen =
                ((apk[i + 20].toInt() and 0xFF) or
                    ((apk[i + 21].toInt() and 0xFF) shl 8)).toLong()
            if (i + 22 + commentLen.toInt() != apk.size) continue
            val cdOffset = u32le(apk, i + 16).toInt()
            return cdOffset.takeIf { it in 32..apk.size }
        }
    }
    return null
}

private fun u32le(b: ByteArray, off: Int): Long =
    (b[off].toLong() and 0xFF) or
        ((b[off + 1].toLong() and 0xFF) shl 8) or
        ((b[off + 2].toLong() and 0xFF) shl 16) or
        ((b[off + 3].toLong() and 0xFF) shl 24)

private fun u64le(b: ByteArray, off: Int): Long =
    u32le(b, off) or (u32le(b, off + 4) shl 32)

/** The SHA-256 of [bytes] as lowercase hex. */
internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

/**
 * The settings "Update" area's lifecycle. From an unchecked [Idle], a check
 * settles to [UpToDate] (the running build is the newest) or
 * [UpdateAvailable] (a newer release exists and can be downloaded); the
 * download runs through [Downloading] (with a separate progress flow) to
 * [ReadyToInstall] (the APK is on disk, ready for the platform installer);
 * the install settles to [Installed] when the platform installer's result
 * is OK (the new version runs once the app restarts) and to [Error] with
 * the concrete failure and the remedy ([installFailureMessage]) when the
 * platform rejects it (the user's own dismissal keeps [ReadyToInstall] —
 * the Install button is the retry). Any other step can settle to [Error]
 * with a plain user-facing message (a network failure, no published
 * release, or no APK asset).
 */
sealed class UpdateState {
    /** No check has been made yet. */
    object Idle : UpdateState()

    /** A check is in flight. */
    object Checking : UpdateState()

    /** Checked; the running build is the newest ([latestVersion] is the release that was checked). */
    data class UpToDate(val currentVersion: String, val latestVersion: String) : UpdateState()

    /** Checked; [latestVersion] is newer than [currentVersion] and [release] carries its APK. */
    data class UpdateAvailable(
        val currentVersion: String,
        val latestVersion: String,
        val release: LatestRelease,
    ) : UpdateState()

    /** Downloading [latestVersion] (the progress is the manager's `progress` flow). */
    data class Downloading(val latestVersion: String) : UpdateState()

    /**
     * [latestVersion] is downloaded to [apkPath]; install it to update.
     * [apkSignerSha256] is the downloaded APK's v2-signature
     * signer-certificate SHA-256 (hex) and [installedSignerSha256] the
     * running app's own v2-signature key SHA-256 (hex) - both read at
     * download time (on the IO dispatcher), or `null` when they could not
     * be read. The install action compares the two ([signaturesConflict]);
     * any `null` defers the signing decision to the platform installer,
     * whose rejection copy already covers a mismatch.
     */
    data class ReadyToInstall(
        val latestVersion: String,
        val apkPath: String,
        val apkSignerSha256: String?,
        val installedSignerSha256: String?,
    ) : UpdateState()

    /**
     * [latestVersion] is installed through the platform installer (its
     * RESULT was OK); the APK is in and restarting the app runs it.
     */
    data class Installed(val latestVersion: String) : UpdateState()

    /** A step failed; [message] is the plain user-facing copy. */
    data class Error(val message: String) : UpdateState()
}
