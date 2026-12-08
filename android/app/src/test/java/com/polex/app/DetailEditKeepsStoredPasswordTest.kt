package com.polex.app

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression for the status-secret change (API contract 2): the detail
 * page's "Edit settings" must source the edit form from the management
 * endpoint (GET /api/servers), which still returns the stored sshPassword
 * by design — NOT from the status row, whose contract-2 shape carries only
 * the masked hasPassword indicator. Saving such a form must PUT the stored
 * password back, not an empty string that a pre-fix backend would have
 * taken as "replace the stored value with nothing" (destroying the
 * credential and the SSH power-off of a password-only server).
 *
 * The screen code under test is the production code, driven through the
 * Compose UI test API (real composition, real clicks, real OkHttp calls)
 * against a tiny local HTTP stand-in backend that records the PUT body —
 * the same pattern as [EditServerRemoveTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApplication::class)
class DetailEditKeepsStoredPasswordTest {

    @get:Rule
    val compose = createAndroidComposeRule<TestDetailActivity>()

    private var serverThread: Thread? = null
    private lateinit var socket: ServerSocket
    private var base = ""
    // One entry per PUT request: the raw JSON body the form submitted.
    private val putBodies = CopyOnWriteArrayList<String>()

    /** The contract-2 status shape the screen polls: the password value is
     *  NOT in it — only the masked hasPassword indicator (a password-only
     *  server, the case where an empty round-trip used to be fatal). */
    private val statusJson = """
        [{"id":1,"name":"test-srv","ip":"192.168.1.50","mac":"AA:BB:CC:DD:EE:FF","port":22,
          "check":"tcp","sshUser":"root","sshKeyPath":"","hasPassword":true,"poweroffCommand":"",
          "online":true,"latencyMs":3,"lastChecked":"2025-01-01T00:00:00Z",
          "lastWolAt":"","lastShutdownAt":""}]
    """.trimIndent()

    /** The management list (documented to still carry the value). */
    private val serversJson = """
        [{"id":1,"name":"test-srv","ip":"192.168.1.50","mac":"AA:BB:CC:DD:EE:FF","port":22,
          "check":"tcp","sshUser":"root","sshKeyPath":"","sshPassword":"stored-pw","poweroffCommand":""}]
    """.trimIndent()

    @Before
    fun setUp() {
        putBodies.clear()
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

        // Point the app's shared prefs + the Api client at the stand-in backend.
        val prefs = compose.activity.getSharedPreferences("polex", Context.MODE_PRIVATE)
        prefs.edit().putString("baseUrl", base).putString("authToken", "tok123").commit()
        Api.authToken = "tok123"
    }

    @After
    fun tearDown() {
        socket.close()
        Api.authToken = null
    }

    /** Serves one connection: reads the request line, headers, and (for the
     *  form's save) the request body, then answers the endpoints the screen
     *  under test calls. */
    private fun serve(conn: Socket) {
        conn.use { s ->
            val in_ = s.getInputStream().bufferedReader()
            val line = in_.readLine() ?: return
            if (line.isBlank()) return
            val parts = line.split(" ")
            if (parts.size < 2) return
            val (method, path) = parts[0] to parts[1]
            var contentLength = 0
            while (true) {
                val h = in_.readLine() ?: break
                if (h.isEmpty()) break
                if (h.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = h.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }
            val body = readBody(in_, contentLength)
            val (code, resp) = when {
                method == "GET" && path == "/api/status" -> 200 to statusJson
                method == "GET" && path == "/api/servers" -> 200 to serversJson
                method == "PUT" && path == "/api/servers/1" -> {
                    putBodies.add(body)
                    200 to """{"ok":true}"""
                }
                else -> 404 to """{"error":"unexpected: $method $path"}"""
            }
            val b = resp.toByteArray()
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

    /** Reads exactly [n] chars (a single [java.io.Reader.read] may return
     *  fewer than requested). */
    private fun readBody(in_: java.io.BufferedReader, n: Int): String {
        if (n <= 0) return ""
        val chars = CharArray(n)
        var read = 0
        while (read < n) {
            val k = in_.read(chars, read, n - read)
            if (k < 0) break
            read += k
        }
        return String(chars, 0, read)
    }

    /** True when at least one node with exactly [text] is composed (a
     *  non-throwing existence check for the retry loops below). */
    private fun hasNode(text: String): Boolean =
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** Polls [block] until it stops throwing (real-time; the screen's HTTP
     *  calls and coroutine callbacks take a few hundred ms on the JVM).
     *  Catches Throwable: JUnit assertions throw AssertionError, an Error. */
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
    fun editFormPrefillsAndSavesTheStoredPasswordFromTheManagementEndpoint() {
        compose.setContent {
            ServerDetailScreen(serverId = 1, onBack = {}, onAuthError = {})
        }
        // The detail page's SSH row reads the masked indicator from the
        // contract-2 status shape (no value present): it still reports a
        // password credential, so the power-off stays configured.
        waitFor("detail page Settings card") {
            compose.onNodeWithText("Settings").assertExists()
        }
        compose.onNodeWithText("Settings").performScrollTo()
        assertTrue(
            "the SSH row must report the password from the masked indicator",
            hasNode("as root (password)")
        )

        // Open the form (the entry is sourced from GET /api/servers, which
        // is the only place the value still comes from). Click retries: the
        // detail page's 15 s auto-refresh recomposes the screen, and a click
        // landing mid-recomposition can be dropped.
        compose.onNodeWithText("Edit settings").performScrollTo()
        waitFor("edit form (Danger zone reachable)") {
            val opened = hasNode("Danger zone")
            if (!opened) compose.onNodeWithText("Edit settings").performClick()
            assertTrue("edit form did not open", opened)
        }

        // Save without touching any field: the PUT must carry the stored
        // password (pre-filled from the management endpoint), not an empty
        // round-trip of the value-less status row.
        compose.onNodeWithText("Save changes").performScrollTo()
        waitFor("PUT /api/servers/1 accepted (form saved)") {
            if (putBodies.isEmpty()) compose.onNodeWithText("Save changes").performClick()
            assertTrue("no PUT recorded yet", putBodies.isNotEmpty())
        }
        val put = putBodies.first()
        assertTrue(
            "PUT body = $put, want the stored password round-tripped, not an empty one",
            put.contains("\"sshPassword\":\"stored-pw\"")
        )
        // The other fields round-trip intact too.
        assertTrue("PUT body = $put, want the name intact", put.contains("\"name\":\"test-srv\""))
        assertEquals("root", extract(put, "sshUser"))
    }

    /** Pulls a top-level string field out of the recorded PUT body (the
     *  stand-in's single-line JSON, no nested objects). */
    private fun extract(json: String, field: String): String {
        val key = "\"$field\":\""
        val i = json.indexOf(key)
        assertTrue("field $field missing from $json", i >= 0)
        return json.substring(i + key.length, json.indexOf('"', i + key.length))
    }
}
