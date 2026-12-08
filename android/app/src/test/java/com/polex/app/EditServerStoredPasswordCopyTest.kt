package com.polex.app

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
 * The backend keeps a server's stored sshPassword when a PUT round-trips an
 * empty one (there is no "clear the password" API), so the shared server
 * form must say so where the SSH password field is edited: clearing the
 * field and saving keeps the stored password, and a user who cleared the
 * user too would otherwise only get the unexplained
 * "sshUser must be set when sshKeyPath or sshPassword is set" 400.
 *
 * The copy must render ONLY when editing an existing server (the
 * keep-on-empty rule applies to a PUT against a stored record) — the
 * add-server form (nothing stored yet) must not carry it.
 *
 * Drives the real [SettingsScreen] menu → the real [ServersScreen] list →
 * the real [EditServerScreen] form through the Compose UI test API (real
 * composition, real clicks) against a tiny local HTTP stand-in backend —
 * the same pattern as [DetailEditKeepsStoredPasswordTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApplication::class)
class EditServerStoredPasswordCopyTest {

    @get:Rule
    val compose = createAndroidComposeRule<TestDetailActivity>()

    private var serverThread: Thread? = null
    private lateinit var socket: ServerSocket

    /** One password-only server — the case where an empty round-trip matters. */
    private val serversJson = """
        [{"id":1,"name":"test-srv","ip":"192.168.1.50","mac":"AA:BB:CC:DD:EE:FF","port":22,
          "check":"tcp","sshUser":"root","sshKeyPath":"","sshPassword":"stored-pw","poweroffCommand":""}]
    """.trimIndent()

    @Before
    fun setUp() {
        socket = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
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
        prefs.edit()
            .putString("baseUrl", "http://127.0.0.1:${socket.localPort}")
            .putString("authToken", "tok123")
            .commit()
        Api.authToken = "tok123"
    }

    @After
    fun tearDown() {
        socket.close()
        Api.authToken = null
    }

    /** Answers the two GETs the flow under test makes. */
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
            val (code, resp) = when {
                method == "GET" && path == "/api/version" ->
                    200 to """{"build":{"sha":"testsha","date":"2025-01-01"},"contract":2}"""
                method == "GET" && path == "/api/servers" -> 200 to serversJson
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

    /** True when at least one node with exactly [text] is composed (a
     *  non-throwing existence check for the retry loops below). */
    private fun hasNode(text: String): Boolean =
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** Polls [block] until it stops throwing (real-time; the pane's HTTP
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

    private fun openServersPane() {
        compose.setContent { SettingsScreen(onBack = {}, onLogout = {}) }
        waitFor("settings menu with the Servers entry") {
            compose.onNodeWithText("Servers", useUnmergedTree = false).assertExists()
        }
        compose.onNodeWithText("Servers", useUnmergedTree = false).performClick()
        waitFor("the server list row") {
            compose.onNodeWithText("test-srv").assertExists()
        }
    }

    // ------------------------------------------------------------------
    // Editing the existing server: the form carries the no-clear copy at
    // the SSH password field (the keep-on-empty rule applies to its PUT).
    // ------------------------------------------------------------------

    @Test
    fun theEditFormSaysTheStoredPasswordCannotBeCleared() {
        openServersPane()

        compose.onNodeWithContentDescription("Edit test-srv").performScrollTo()
        waitFor("edit form (save action present)") {
            if (!hasNode("Save changes")) {
                compose.onNodeWithContentDescription("Edit test-srv").performClick()
            }
            compose.onNodeWithText("Save changes").assertExists()
        }

        // The copy sits by the SSH password field and names the behavior:
        // clearing the field and saving keeps the stored password.
        compose.onNodeWithText(NO_CLEAR_COPY).performScrollTo()
        compose.onNodeWithText(NO_CLEAR_COPY).assertIsDisplayed()
    }

    // ------------------------------------------------------------------
    // Adding a new server: nothing is stored yet, so the keep-on-empty
    // note must NOT appear on the add form.
    // ------------------------------------------------------------------

    @Test
    fun theAddFormOmitsTheNoClearCopy() {
        openServersPane()

        compose.onNodeWithContentDescription("Add server").performClick()
        waitFor("add form (SSH password field present)") {
            compose.onNodeWithText("SSH password (optional)").assertExists()
        }

        compose.onNodeWithText(NO_CLEAR_COPY).assertDoesNotExist()
    }

    private companion object {
        /** The form's copy (SettingsScreen's EditServerScreen): the stored
         *  password survives a save with the field cleared. */
        const val NO_CLEAR_COPY =
            "A stored SSH password can't be cleared through this form: saving keeps the stored password. Enter a new value to replace it."
    }
}
