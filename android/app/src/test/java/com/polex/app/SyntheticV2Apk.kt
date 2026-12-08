package com.polex.app

import java.util.Base64

/**
 * Builds synthetic APK byte arrays carrying a modern-layout APK Signing
 * Block, for the tests of [apkSignerFingerprint] and the pane's
 * signature-conflict path.
 *
 * The layout is the real one (the geometry verified byte-for-byte against
 * the released polex APKs): a filler entry area, then the signing block
 * ([u64 size]["pairs"[u64 pair size][u32 block id][pair bytes]...][u64
 * size]["APK Sig Block 42"]) sitting immediately before a central-directory
 * marker and an EOCD whose recorded CD offset points at it. Only the
 * surface [apkSignerFingerprint] reads (EOCD -> CD offset -> footer magic
 * -> header size -> pairs -> v2 data) is real; the entry area and the CD
 * content are filler (the parser never looks inside them).
 *
 * The v2 pair data uses the AGP 8.5 fixed layout the parser expects: 60
 * bytes of filler (the digest/attribute fields), then the certificates
 * triple [u32 field size][u32 cert length][cert] at +60/+64/+68.
 */
object SyntheticV2Apk {

    private const val V2_BLOCK_ID = 0x7109871A
    private const val OTHER_BLOCK_ID = 0x42726577 // a non-v2 pair id (padding stand-in)

    /**
     * A synthetic APK with one v2 pair carrying [signerCertDer].
     * [certFieldSizeOverride] breaks the field/length consistency (the
     * parser must yield `null`); [withFooterMagic] drops the block's
     * footer magic (the legacy-layout shape the parser must reject);
     * [pairId] swaps the v2 id for a non-v2 one (no v2 pair -> `null`).
     */
    fun apk(
        signerCertDer: ByteArray,
        certFieldSizeOverride: Int? = null,
        withFooterMagic: Boolean = true,
        pairId: Int = V2_BLOCK_ID,
    ): ByteArray {
        val v2Data = v2Data(signerCertDer, certFieldSizeOverride)
        val pair = pair(pairId, v2Data)
        val block = block(pair, withFooterMagic)
        val filler = ByteArray(64) { (it % 7).toByte() }
        val cdStart = filler.size + block.size
        val cd = ByteArray(20) { 0x00 }
        cd[0] = 0x50.toByte(); cd[1] = 0x4B.toByte(); cd[2] = 0x01.toByte(); cd[3] = 0x02.toByte()
        val eocd = ByteArray(22)
        eocd[0] = 0x50.toByte(); eocd[1] = 0x4B.toByte(); eocd[2] = 0x05.toByte(); eocd[3] = 0x06.toByte()
        putU32(eocd, 16, cdStart.toLong())
        return filler + block + cd + eocd
    }

    /** The AGP 8.5 v2 data: 60 filler bytes, then the cert triple. */
    private fun v2Data(cert: ByteArray, fieldSizeOverride: Int?): ByteArray {
        val fieldSize = fieldSizeOverride ?: cert.size + 4
        val out = ByteArray(68 + cert.size)
        putU32(out, 60, fieldSize.toLong())
        putU32(out, 64, cert.size.toLong())
        cert.copyInto(out, 68)
        return out
    }

    private fun pair(id: Int, data: ByteArray): ByteArray {
        val out = ByteArray(12 + data.size)
        putU64(out, 0, (12L + data.size.toLong()))
        putU32(out, 8, id.toLong())
        data.copyInto(out, 12)
        return out
    }

    /** The signing block: header size, the pair content, footer size + magic. */
    private fun block(content: ByteArray, withMagic: Boolean): ByteArray {
        val size = content.size + 24L // AOSP: the size field excludes the leading 8
        val out = ByteArray(8 + content.size + 24)
        putU64(out, 0, size)
        content.copyInto(out, 8)
        putU64(out, 8 + content.size, size)
        if (withMagic) {
            "APK Sig Block 42".toByteArray(Charsets.US_ASCII).copyInto(out, 16 + content.size)
        }
        return out
    }

    private fun putU32(b: ByteArray, off: Int, v: Long) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v shr 8) and 0xFF).toByte()
        b[off + 2] = ((v shr 16) and 0xFF).toByte()
        b[off + 3] = ((v shr 24) and 0xFF).toByte()
    }

    private fun putU64(b: ByteArray, off: Int, v: Long) {
        putU32(b, off, v)
        putU32(b, off + 4, v shr 32)
    }

    /**
     * The fixture signer certificate (a throwaway self-signed X.509, DER)
     * and its SHA-256 - a DIFFERENT key from whatever the test's
     * "installed app" claims to be (see [FAKE_INSTALLED_SHA256]).
     */
    val FIXTURE_SIGNER_CERT: ByteArray =
        Base64.getDecoder().decode(
            "MIIDezCCAmOgAwIBAgIUa6QHp2HNv37iZ/c+km53uFh88i8wDQYJKoZIhvcNAQELBQ" +
                "AwTTEbMBkGA1UEAwwSUG9sZVggVGVzdCBGaXh0dXJlMREwDwYDVQQLDAhIb21l" +
                "IExhYjEOMAwGA1UECgwFanNudG8xCzAJBgNVBAYTAlVTMB4XDTI2MTIwODE3" +
                "MjkwMVoXDTM2MTIwNTE3MjkwMVowTTEbMBkGA1UEAwwSUG9sZVggVGVzdCBG" +
                "aXh0dXJlMREwDwYDVQQLDAhIb21lIExhYjEOMAwGA1UECgwFanNudG8xCzAJ" +
                "BgNVBAYTAlVTMIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAtwze" +
                "DR+DXDo6Ix5JeMK398T9FHyLcH4kJVXm5ei37lHXhaz4ELXi2G7pwyFjKNG1" +
                "5cpWgEEqMWL9lssI+okYOW0awcYqCx5kZqISbyRkjOKjZ0wFSmj6xrKWIH/M" +
                "bt0/MJiVuIURZYuOJUA+322sI0BJM/LYa7WYoh8fySiVKMIqgDCJyj2yddCO" +
                "jSTKUHcL6ZLIyr1t5+BfTsEX7yix8eqHOSBCZeKTjqN//p9XmZ902NIFH51j" +
                "akIzqvPJHxOqKzdlRM5zrfY3oKiqcka2zxaWOW2kPmi/uoCac+wqSzxwUyiz" +
                "MEx9VAr7gf2AdOlpr1O68IRq5oS0aXJ1i6BYGwIDAQABo1MwUTAdBgNVHQ4E" +
                "FgQUHYHDRSmy84l8nagkHjGP1FkMhdwwHwYDVR0jBBgwFoAUHYHDRSmy84l8" +
                "nagkHjGP1FkMhdwwDwYDVR0TAQH/BAUwAwEB/zANBgkqhkiG9w0BAQsFAAOC" +
                "AQEAKq621cxhf/5dJSVM2dbjXKhpwhZZMPXgKV3Zv1iDOs6sKrVw5+Ti8+hN" +
                "aTNGgK60RGXHzwPCPTJbzhMJYOjnqTqA8gxIXDiXzzodHkYoccUqYJDTZujh" +
                "m5LpJNtp5v42pznwFeGVsttMegyFLewm1lHBpHNPkLwfIK+hqBQjPCc3+OD0" +
                "wkKvjp1xFY4F9k/xEfsh1ZjhH6UFeXQieHgqSWPMnkRbwPUexKgXTZsx3mfs" +
                "chfy21P2T4mB6azIwPJrTJRLslaMylw6OoGAbgDlXDtAWToA0xvut/w/oCdG" +
                "p4Tt44PkdmvkOD+OkwwSGBaILo+leYVbjJiKXENANFchGA==",
        )

    /** The fixture signer certificate's SHA-256 (lowercase hex). */
    const val FIXTURE_SIGNER_SHA256 =
        "e7002b7fd8b3dc5a13628a5f00c7b5ab2acbf2b815edf4cc3bfb7191ec9c8547"

    /**
     * A stand-in for the RUNNING app's signing-certificate SHA-256:
     * different from [FIXTURE_SIGNER_SHA256], so the fixture APK and the
     * "installed" identity conflict.
     */
    const val FAKE_INSTALLED_SHA256 =
        "1111111111111111111111111111111111111111111111111111111111111111"
}
