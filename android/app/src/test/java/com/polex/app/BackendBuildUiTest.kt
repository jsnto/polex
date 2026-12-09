package com.polex.app

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The settings menu footer's backend-build display, driven through the real
 * [SettingsScreen] menu — real composition, real [Api] OkHttp call — with
 * the backend stood in by a tiny local HTTP server (the same pattern as
 * [WidgetSettingsPaneTest]).
 *
 * The footer shows the app's own semver (the app keeps its release
 * versions) beside the backend's BUILD STAMP (sha + date, from
 * GET /api/version) and warns only on a CONTRACT gap — the backend's API
 * contract version below the app's required minimum (REQUIRED_API_CONTRACT
 * = 1). Coverage:
 *
 *  - a stamped backend renders the short sha + the build date and no
 *    warning (the contract meets the minimum);
 *  - a reachable backend that predates the stamp (the old
 *    `{"version": "..."}` shape) renders "unknown" and no warning (a
 *    connection failure is not a gap, and a pre-stamp backend is assumed
 *    to still speak the current contract);
 *  - a backend whose contract is below the minimum shows the gap warning.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApplication::class)
class BackendBuildUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<TestDetailActivity>()

    private lateinit var serverThread: Thread
    private lateinit var socket: ServerSocket
    private lateinit var base: String

    /** The body served for GET /api/version (status 200). */
    @Volatile
    private var versionBody: String = ""

    private fun stampedBody(contract: Int): String =
        """{"build":{"sha":"949685f0a1b2c3d4e5f6a7b8c9d0","date":"2026-01-15T12:34:56Z"},"contract":$contract}"""

    @Before
    fun setUp() {
        versionBody = stampedBody(1)
        socket = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        base = "http://127.0.0.1:${socket.localPort}"
        serverThread = Thread {
            while (!socket.isClosed) {
                val conn = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                Thread { serve(conn) }.also { it.isDaemon = true }.start()
            }
        }.also { it.isDaemon = true; it.start() }

        val prefs = compose.activity.getSharedPreferences("polex", Context.MODE_PRIVATE)
        prefs.edit().putString("baseUrl", base).putString("authToken", "tok123").commit()
        Api.authToken = "tok123"
    }

    @After
    fun tearDown() {
        socket.close()
        Api.authToken = null
    }

    private fun serve(conn: Socket) {
        conn.use { s ->
            val in_ = s.getInputStream().bufferedReader()
            val line = in_.readLine() ?: return
            if (line.isBlank()) return
            val parts = line.split(" ")
            if (parts.size < 2) return
            val (method, path) = parts[0] to parts[1]
            while (true) {
                val h = in_.readLine() ?: break
                if (h.isEmpty()) break
            }
            val (code, body) = when {
                method == "GET" && path == "/api/version" -> 200 to versionBody
                else -> 404 to """{"error":"unexpected: $method $path"}"""
            }
            val b = body.toByteArray()
            val out = s.getOutputStream()
            out.write(
                (
                    "HTTP/1.1 $code OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${b.size}\r\nConnection: close\r\n\r\n"
                ).toByteArray()
            )
            out.write(b)
            out.flush()
        }
    }

    /** Composes the settings menu (the footer renders there). */
    private fun openMenu() {
        compose.setContent { SettingsScreen(onBack = {}, onLogout = {}) }
        waitFor("the settings menu") {
            compose.onNodeWithText("Settings").assertExists()
        }
    }

    /** Polls [block] until it stops throwing (real-time; the footer's HTTP
     *  call and coroutine callbacks take a few hundred ms on the JVM). */
    private fun waitFor(what: String, deadlineMs: Long = 30_000, block: () -> Unit) {
        val end = System.currentTimeMillis() + deadlineMs
        while (true) {
            try {
                block()
                return
            } catch (e: Throwable) {
                if (System.currentTimeMillis() >= end) {
                    throw AssertionError("timed out waiting for: $what", e)
                }
            }
            Thread.sleep(100)
        }
    }

    @Test
    fun theMenuShowsTheBackendBuildStampAndNoWarning() {
        openMenu()
        waitFor("the footer to render the backend build stamp") {
            // The short sha (7 chars — git's oneline convention) + the full
            // build date, " · "-joined (backendBuildLabel).
            compose.onNodeWithText("949685f · 2026-01-15T12:34:56Z").assertExists()
        }
        compose.onNodeWithText("Backend build").assertExists()
        // The app keeps its own semver beside the backend build.
        compose.onNodeWithText("App version").assertExists()
        compose.onNodeWithText("1.8").assertExists()
        // Contract 1 meets the required minimum: no warning.
        compose.onNodeWithText("Backend is on API contract", substring = true).assertDoesNotExist()
    }

    @Test
    fun aLegacyBackendWithoutTheStampShowsUnknownAndNoWarning() {
        // The pre-stamp response shape: 200 + JSON, but no build/contract
        // fields — reachable yet unknown (NOT "unreachable"), and no gap
        // warning (a missing contract is "unknown", not a gap).
        versionBody = """{"version":"1.2"}"""
        openMenu()
        waitFor("the footer to render the unknown-build fallback") {
            compose.onNodeWithText("unknown").assertExists()
        }
        compose.onNodeWithText("Backend build").assertExists()
        compose.onNodeWithText("unreachable").assertDoesNotExist()
        compose.onNodeWithText("Backend is on API contract", substring = true).assertDoesNotExist()
    }

    @Test
    fun aContractBelowTheMinimumShowsTheGapWarning() {
        // Contract 0 is below the app's required minimum (1): the footer
        // highlights the backend row and shows the one-line gap warning.
        versionBody = stampedBody(0)
        openMenu()
        waitFor("the footer to render the contract-gap warning") {
            compose.onNodeWithText(
                "Backend is on API contract v0, but this app needs v1 or newer. Update the backend.",
            ).assertExists()
        }
        // The stamp itself is still shown (the warning is additive).
        compose.onNodeWithText("949685f · 2026-01-15T12:34:56Z").assertExists()
    }
}
