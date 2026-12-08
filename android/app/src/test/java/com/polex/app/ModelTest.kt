package com.polex.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for the server status/config model (Model.kt), covering
 * the SSH power-off fields (sshUser/sshKeyPath/sshPassword), the
 * sshConfigured predicate, and lastShutdownAt. No device/emulator needed.
 */
class ModelTest {

    private fun statusJson(
        sshUser: String = "",
        sshKeyPath: String = "",
        sshPassword: String = "",
        poweroffCommand: String = "",
        lastShutdownAt: String = "",
    ): String = """
        [
          {
            "id": 1,
            "name": "NAS",
            "ip": "192.168.1.10",
            "mac": "AA:BB:CC:DD:EE:01",
            "port": 22,
            "check": "tcp",
            "sshUser": "$sshUser",
            "sshKeyPath": "$sshKeyPath",
            "sshPassword": "$sshPassword",
            "poweroffCommand": "$poweroffCommand",
            "online": true,
            "latencyMs": 3,
            "lastChecked": "2026-09-09T01:27:07Z",
            "lastWolAt": "",
            "lastShutdownAt": "$lastShutdownAt"
          }
        ]
    """.trimIndent()

    @Test
    fun parseStatusArrayReadsSshAndShutdownFields() {
        val items = parseStatusArray(
            statusJson(
                sshUser = "root",
                sshKeyPath = "/app/keys/polex",
                sshPassword = "s3cret",
                poweroffCommand = "echo bye-bye",
                lastShutdownAt = "2026-09-09T02:00:00Z",
            ),
        )
        assertEquals(1, items.size)
        val s = items[0]
        assertEquals("root", s.sshUser)
        assertEquals("/app/keys/polex", s.sshKeyPath)
        assertEquals("s3cret", s.sshPassword)
        assertEquals("echo bye-bye", s.poweroffCommand)
        assertEquals("2026-09-09T02:00:00Z", s.lastShutdownAt)
        assertTrue(s.sshConfigured())
    }

    @Test
    fun parseStatusArrayToleratesMissingNewFields() {
        // A response from a backend that predates the SSH shutdown fields:
        // the new fields must parse as empty strings, not crash.
        val oldBackendJson = """
            [
              {
                "id": 1, "name": "NAS", "ip": "192.168.1.10", "mac": "",
                "port": 22, "check": "tcp", "online": false, "latencyMs": 0,
                "lastChecked": "never", "lastWolAt": ""
              }
            ]
        """.trimIndent()
        val items = parseStatusArray(oldBackendJson)
        assertEquals(1, items.size)
        assertEquals("", items[0].sshUser)
        assertEquals("", items[0].sshKeyPath)
        assertEquals("", items[0].sshPassword)
        assertEquals("", items[0].poweroffCommand)
        assertEquals("", items[0].lastShutdownAt)
        assertFalse(items[0].sshConfigured())
    }

    @Test
    fun parseServerArrayReadsSshFields() {
        val body = """
            [
              {
                "id": 2, "name": "WS", "ip": "192.168.1.11", "mac": "",
                "port": 22, "check": "tcp", "sshUser": "admin", "sshKeyPath": "~/keys/polex", "sshPassword": "pw", "poweroffCommand": "shutdown -h now"
              }
            ]
        """.trimIndent()
        val items = parseServerArray(body)
        assertEquals(1, items.size)
        assertEquals("admin", items[0].sshUser)
        assertEquals("~/keys/polex", items[0].sshKeyPath)
        assertEquals("pw", items[0].sshPassword)
        assertEquals("shutdown -h now", items[0].poweroffCommand)

        // Missing fields (legacy backend) → empty, not a crash.
        val legacy = parseServerArray("""[{"id":3,"name":"x","ip":"1.2.3.4","mac":"","port":22,"check":"tcp"}]""")
        assertEquals("", legacy[0].sshUser)
        assertEquals("", legacy[0].sshKeyPath)
        assertEquals("", legacy[0].sshPassword)
        assertEquals("", legacy[0].poweroffCommand)
    }

    @Test
    fun serverToJsonCarriesSshFields() {
        val json = serverToJson("NAS", "192.168.1.10", "AA:BB:CC:DD:EE:01", 22, "tcp", "root", "/keys/polex", "s3cret", "echo bye")
        val o = JSONObject(json)
        assertEquals("root", o.getString("sshUser"))
        assertEquals("/keys/polex", o.getString("sshKeyPath"))
        assertEquals("s3cret", o.getString("sshPassword"))
        assertEquals("echo bye", o.getString("poweroffCommand"))
        assertEquals("NAS", o.getString("name"))
    }

    @Test
    fun serverToJsonDefaultsSshFieldsToEmpty() {
        // A server without SSH power-off must serialize empty (not absent,
        // not null) so the backend validation sees all credentials empty.
        val json = serverToJson("NAS", "192.168.1.10", "", 22, "ping")
        val o = JSONObject(json)
        assertEquals("", o.getString("sshUser"))
        assertEquals("", o.getString("sshKeyPath"))
        assertEquals("", o.getString("sshPassword"))
        assertEquals("", o.getString("poweroffCommand"))
    }

    @Test
    fun effectivePoweroffCommandFallsBackToDefault() {
        // Empty field → the backend default; a set value → verbatim.
        val base = SrvStatus(
            id = 1, name = "NAS", ip = "192.168.1.10", mac = "", port = 22,
            check = "tcp", sshUser = "root", sshKeyPath = "/keys/polex", sshPassword = "",
            poweroffCommand = "", online = true, latencyMs = 0, lastChecked = "",
            lastWolAt = "", lastShutdownAt = "",
        )
        assertEquals(DEFAULT_POWEROFF_COMMAND, base.effectivePoweroffCommand())
        assertEquals("sudo systemctl poweroff", DEFAULT_POWEROFF_COMMAND)
        assertEquals("echo bye", base.copy(poweroffCommand = "echo bye").effectivePoweroffCommand())
    }

    @Test
    fun sshConfiguredGatesOnUserPlusAnyCredential() {
        // Mirrors the backend predicate: the user plus at least one of
        // key path / password must be set.
        val base = SrvStatus(
            id = 1, name = "NAS", ip = "192.168.1.10", mac = "", port = 22,
            check = "tcp", sshUser = "", sshKeyPath = "", sshPassword = "",
            online = true, latencyMs = 0, lastChecked = "",
            lastWolAt = "", lastShutdownAt = "",
        )
        assertFalse(base.sshConfigured())
        assertFalse(base.copy(sshUser = "root").sshConfigured())
        assertFalse(base.copy(sshKeyPath = "/keys/polex").sshConfigured())
        assertFalse(base.copy(sshPassword = "secret").sshConfigured())
        assertFalse(base.copy(sshKeyPath = "/keys/polex", sshPassword = "secret").sshConfigured())
        assertTrue(base.copy(sshUser = "root", sshKeyPath = "/keys/polex").sshConfigured())
        assertTrue(base.copy(sshUser = "root", sshPassword = "secret").sshConfigured())
        assertTrue(base.copy(sshUser = "root", sshKeyPath = "/keys/polex", sshPassword = "secret").sshConfigured())
    }

    // ---- hasPassword presence indicator (API contract 2) --------------------------------

    @Test
    fun sshConfiguredReadsTheMaskedHasPasswordIndicator() {
        // The contract-2 status shape: no sshPassword value, only the
        // masked hasPassword indicator. A password-only SSH server (no key
        // path) must still gate power off as configured.
        val contract2 = """
            [
              {
                "id": 1, "name": "NAS", "ip": "192.168.1.10", "mac": "",
                "port": 22, "check": "tcp", "sshUser": "root", "sshKeyPath": "",
                "hasPassword": true, "poweroffCommand": "",
                "online": true, "latencyMs": 0, "lastChecked": "never",
                "lastWolAt": "", "lastShutdownAt": ""
              }
            ]
        """.trimIndent()
        val items = parseStatusArray(contract2)
        assertEquals(1, items.size)
        assertEquals("", items[0].sshPassword) // the value is no longer in the response
        assertTrue(items[0].hasPassword)
        assertTrue(items[0].sshConfigured())

        // Indicator false and no value: not configured (a user alone is off).
        val none = parseStatusArray(contract2.replace("\"hasPassword\": true", "\"hasPassword\": false"))
        assertEquals("", none[0].sshPassword)
        assertFalse(none[0].hasPassword)
        assertFalse(none[0].sshConfigured())

        // No user is never configured, even with the indicator set.
        val noUser = parseStatusArray(contract2.replace("\"sshUser\": \"root\"", "\"sshUser\": \"\""))
        assertTrue(noUser[0].hasPassword)
        assertFalse(noUser[0].sshConfigured())
    }

    @Test
    fun sshConfiguredFallsBackToTheEchoedPasswordOnOldBackends() {
        // The contract-1 status shape: the value is echoed and hasPassword
        // is absent — the fallback keeps password-only servers usable until
        // the backend is on contract 2.
        val contract1 = """
            [
              {
                "id": 1, "name": "NAS", "ip": "192.168.1.10", "mac": "",
                "port": 22, "check": "tcp", "sshUser": "root", "sshKeyPath": "",
                "sshPassword": "pw", "poweroffCommand": "",
                "online": true, "latencyMs": 0, "lastChecked": "never",
                "lastWolAt": "", "lastShutdownAt": ""
              }
            ]
        """.trimIndent()
        val items = parseStatusArray(contract1)
        assertEquals(1, items.size)
        assertEquals("pw", items[0].sshPassword)
        assertFalse(items[0].hasPassword) // the absent field parses as false
        assertTrue(items[0].sshConfigured())
    }

    // ---- parseBackendBuild (GET /api/version) --------------------------------

    @Test
    fun parseBackendBuildReadsTheStampAndContract() {
        val body = """{"build":{"sha":"949685f0a1b2c3d4e5f6","date":"2026-01-15T12:34:56Z"},"contract":1}"""
        val b = parseBackendBuild(body)
        assertEquals("949685f0a1b2c3d4e5f6", b?.sha)
        assertEquals("2026-01-15T12:34:56Z", b?.date)
        assertEquals(1, b?.contract)
    }

    @Test
    fun aLegacyResponseWithoutTheStampParsesAllNull() {
        // The pre-stamp shape ({"version": "<semver>"}) still answers 200:
        // reachable, but unknown build — NOT a fetch failure (null result).
        val b = parseBackendBuild("""{"version":"1.2"}""")
        assertEquals(BackendBuild(null, null, null), b)
    }

    @Test
    fun missingPartsParseAsNull() {
        val noContract = parseBackendBuild("""{"build":{"sha":"dev","date":"unspecified"}}""")
        assertEquals("dev", noContract?.sha)
        assertEquals("unspecified", noContract?.date)
        assertNull(noContract?.contract)

        val noBuild = parseBackendBuild("""{"contract":1}""")
        assertNull(noBuild?.sha)
        assertNull(noBuild?.date)
        assertEquals(1, noBuild?.contract)
    }

    @Test
    fun aNonNumericContractCountsAsAbsent() {
        val b = parseBackendBuild("""{"contract":"soon"}""")
        assertNull(b?.contract)
    }

    @Test
    fun blankStampPartsParseAsNull() {
        val b = parseBackendBuild("""{"build":{"sha":"","date":"  "},"contract":1}""")
        assertEquals(BackendBuild(null, null, 1), b)
    }

    @Test
    fun aNonObjectBodyIsUnusable() {
        assertNull(parseBackendBuild("<html>not json</html>"))
        assertNull(parseBackendBuild(""))
        assertNull(parseBackendBuild("[]"))
        assertNull(parseBackendBuild(""""just a string"""))
    }
}
