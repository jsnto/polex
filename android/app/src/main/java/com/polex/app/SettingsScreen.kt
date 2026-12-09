package com.polex.app

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Which sub-screen the settings menu shows. */
private enum class SettingsPane { Menu, Backend, Servers, Widget, Update }

/**
 * Minimal settings menu: Backend, Servers, Widget, Update, Log out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onLogout: () -> Unit) {
    var pane by remember { mutableStateOf(SettingsPane.Menu) }
    // Server being edited (null = not on the edit screen). SrvEntry carries
    // its own id, so no extra pair is needed.
    var editTarget by remember { mutableStateOf<SrvEntry?>(null) }

    // editTarget != null takes over the whole settings area (new or edit);
    // id == 0 is the "new server" sentinel (real ids start at 1).
    val editing = editTarget != null

    // Hardware/system back must navigate *within* settings (edit → servers →
    // menu → dashboard) instead of finishing the activity and exiting the app.
    BackHandler {
        when {
            editing -> {
                editTarget = null
                pane = SettingsPane.Servers
            }
            pane != SettingsPane.Menu -> pane = SettingsPane.Menu
            else -> onBack() // dashboard; its default back leaves the app
        }
    }

    when (pane) {
        SettingsPane.Menu -> MenuPane(
            onBackend = { pane = SettingsPane.Backend },
            onServers = { pane = SettingsPane.Servers },
            onWidget = { pane = SettingsPane.Widget },
            onUpdate = { pane = SettingsPane.Update },
            onLogout = onLogout,
            onBack = onBack,
        )
        SettingsPane.Backend -> if (!editing) BackendScreen(onBack = { pane = SettingsPane.Menu })
        SettingsPane.Servers -> if (!editing) ServersScreen(
            onBack = { pane = SettingsPane.Menu },
            onAdd = { editTarget = SrvEntry(0, "", "", "", 22, "tcp") },
            onEdit = { _, entry -> editTarget = entry },
        )
        SettingsPane.Widget -> if (!editing) WidgetScreen(onBack = { pane = SettingsPane.Menu })
        SettingsPane.Update -> if (!editing) UpdatePane(onBack = { pane = SettingsPane.Menu })
    }
    if (editing) {
        val target = editTarget!!
        EditServerScreen(
            server = if (target.id == 0) null else target,
            isNew = target.id == 0,
            onBack = {
                editTarget = null
                pane = SettingsPane.Servers
            },
            onAuthError = onLogout,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MenuPane(
    onBackend: () -> Unit,
    onServers: () -> Unit,
    onWidget: () -> Unit,
    onUpdate: () -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    // Backend build display: the footer shows the app's own semver (the app
    // keeps its release versions; its release tags + the Update flow are the
    // self-update mechanism) beside the backend's BUILD STAMP — commit sha +
    // build date, from GET /api/version. The two are no longer compared
    // against each other (the backend has no semver of its own); the footer
    // warns only on a CONTRACT gap — the backend's API contract version
    // below the app's required minimum (REQUIRED_API_CONTRACT). An
    // unreachable backend is "unreachable" (a neutral state, not a gap),
    // and a reachable backend that predates the stamp renders as "unknown".
    val appVersion = BuildConfig.VERSION_NAME
    var backendBuild by remember { mutableStateOf<BackendBuild?>(null) }
    LaunchedEffect(Unit) { backendBuild = Api.getBackendBuild(context) }
    val contractWarning = contractGapWarning(backendBuild?.contract)
    // The "Update" area's live state (its menu-row subtitle tracks it).
    val updateState by Updates.manager(context).state.collectAsState(UpdateState.Idle)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MenuRow(icon = Icons.Default.Settings, title = "Backend", subtitle = Prefs.base(context), onClick = onBackend)
            MenuRow(icon = Icons.Filled.Dns, title = "Servers", subtitle = "Add, edit or remove servers", onClick = onServers)
            MenuRow(icon = Icons.Filled.GridView, title = "Widget", subtitle = "What the home-screen widget shows", onClick = onWidget)
            // The app's self-update (the app is sideloaded - there is no
            // store): check the public GitHub releases for a newer build
            // and install the newest release's APK. The subtitle tracks the
            // live update state (the pane shows the full state + actions).
            MenuRow(icon = Icons.Filled.SystemUpdate, title = "Update", subtitle = updateState.subtitle(), onClick = onUpdate)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    VersionRow("App version", appVersion, highlighted = false)
                    VersionRow(
                        "Backend build",
                        backendBuild?.let { backendBuildLabel(it.sha, it.date) }
                            ?: if (backendBuild == null) "unreachable" else "unknown",
                        highlighted = contractWarning != null,
                    )
                    contractWarning?.let {
                        Text(it, color = WarnAmber, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
                Text("Log out")
            }
        }
    }
}

@Composable
private fun MenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
private fun VersionRow(
    label: String,
    value: String,
    highlighted: Boolean,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = if (highlighted) WarnAmber else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (highlighted) WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The "Update" area's live subtitle for the settings menu row (the pane
 * shows the full state + the actions).
 */
private fun UpdateState.subtitle(): String = when (this) {
    UpdateState.Idle -> "Check for a newer version"
    UpdateState.Checking -> "Checking…"
    is UpdateState.UpToDate -> "Up to date (v$currentVersion)"
    is UpdateState.UpdateAvailable -> "Update available: v$latestVersion"
    is UpdateState.Downloading -> "Downloading v$latestVersion…"
    is UpdateState.ReadyToInstall -> "v$latestVersion ready to install"
    is UpdateState.Installed -> "v$latestVersion installed - restart the app"
    is UpdateState.Error -> "Check for updates"
}

/**
 * The settings "Update" area: whether the running build is the newest
 * public release of the app's own repository, and (when it is not) the
 * actions to download and install the newest one. The app is sideloaded as
 * an APK (there is no store), so the check reads the public GitHub
 * releases page (no embedded token - the repository is public) and the
 * update installs the newest release's APK asset through the platform's
 * own installer.
 *
 * The pane is presentational: it renders the [UpdateState] the manager
 * publishes and the download's [progress], and calls the manager's actions.
 * The engine (the fetch, the download, the [androidx.core.content.FileProvider]
 * uri, the install intent, and the "install unknown apps" gate) is
 * [UpdateManager]; the version ordering and the response parse are the
 * pure domain in UpdateCheck.kt.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdatePane(onBack: () -> Unit) {
    val context = LocalContext.current
    // The install + the "install unknown apps" settings are Activity-bound
    // (startActivity), so the pane hands the activity to the manager's
    // install action (LocalContext.current is the hosting activity).
    val activity = context as? Activity
    val manager = Updates.manager(context)
    // The area's state (the check result, the download, the install
    // readiness) + the download's progress.
    val updateState by manager.state.collectAsState(UpdateState.Idle)
    val updateProgress by manager.progress.collectAsState(0f)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Update") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Current version", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "polex v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // The running build is the version the check compares
                    // against; the area's live state + the download's
                    // progress render below it.
                    UpdateStatus(updateState, updateProgress)
                }
            }
            // Check the releases page for a newer build. It is live except
            // while a check or a download is in flight and while an APK is
            // already downloaded and awaiting install (re-checking there
            // would lose the ready-to-install state, so the Install button
            // is the live action) or already installed (this process is the
            // OLD build; re-checking would just re-offer what was just
            // installed — restart the app instead).
            Button(
                onClick = { manager.checkForLatest() },
                enabled = updateState !is UpdateState.Checking &&
                    updateState !is UpdateState.Downloading &&
                    updateState !is UpdateState.ReadyToInstall &&
                    updateState !is UpdateState.Installed,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Check for latest version")
            }
            // Download the newest release's APK (enabled only while a newer
            // release is known to exist - the check's UpdateAvailable).
            Button(
                onClick = { manager.updateToLatest() },
                enabled = updateState is UpdateState.UpdateAvailable,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Update to latest")
            }
            // Install the downloaded APK (enabled only once the download has
            // settled ReadyToInstall): gated on the phone's "install unknown
            // apps" permission, which the engine opens for the user when it
            // is missing. The launch goes through the activity's registered
            // ActivityResult route (the engine's installLaunchRoute, set in
            // MainActivity.onCreate), so a rejected install surfaces the
            // platform's failure (the engine's onInstallResult) instead of
            // idling here.
            Button(
                onClick = { activity?.let { manager.requestInstall(it) } },
                enabled = updateState is UpdateState.ReadyToInstall && activity != null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Install now")
            }
        }
    }
}

/**
 * The "Update" area's status copy for the current [UpdateState]: the plain
 * result of a check (up to date / an update is available / a failure's
 * message), the in-flight check, and the download's live progress bar +
 * percentage.
 */
@Composable
private fun UpdateStatus(state: UpdateState, progress: Float) {
    val scheme = MaterialTheme.colorScheme
    when (state) {
        UpdateState.Idle -> Text(
            "Check the releases page to see if a newer version is out.",
            style = MaterialTheme.typography.bodyMedium,
        )
        UpdateState.Checking -> Text(
            "Checking for a newer version\u2026",
            style = MaterialTheme.typography.bodyMedium,
        )
        is UpdateState.UpToDate -> Text(
            "You're up to date (current version v${state.currentVersion}).",
            style = MaterialTheme.typography.bodyMedium,
        )
        is UpdateState.UpdateAvailable -> Text(
            "Update available: v${state.latestVersion} (you have v${state.currentVersion}).",
            style = MaterialTheme.typography.bodyMedium,
        )
        is UpdateState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Downloading v${state.latestVersion}\u2026 ${percent(progress)}",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        is UpdateState.ReadyToInstall -> Text(
            "Downloaded v${state.latestVersion}. Install it to update.",
            style = MaterialTheme.typography.bodyMedium,
        )
        is UpdateState.Installed -> Text(
            "Installed v${state.latestVersion}. Close the app and reopen it to run the new version.",
            style = MaterialTheme.typography.bodyMedium,
        )
        is UpdateState.Error -> Text(
            state.message,
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.error,
        )
    }
}

/** The download's fraction (0..1) as a percentage label. */
private fun percent(progress: Float): String = "${(progress.coerceIn(0f, 1f) * 100).toInt()}%"

/** Backend URL editor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackendScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var baseUrl by remember { mutableStateOf(Prefs.base(context)) }
    var saved by remember { mutableStateOf(false) }
    // Result of the post-save connection attempt: null = checking,
    // true = backend reachable, false = unreachable. Saving the URL is what
    // kicks off the connection attempt against the (possibly new) backend —
    // and whenever the dashboard is (re)entered its first check runs
    // immediately, so a reachable backend un-grays the list and refreshes
    // the data without further user action.
    var reachable by remember { mutableStateOf<Boolean?>(null) }

    fun saveUrl() {
        Prefs.setBase(context, baseUrl)
        saved = true
        reachable = null
        // Connection attempt against the (possibly new) backend, plus a
        // widget cache refresh when it answers.
        val probed = Api.base(context)
        scope.launch {
            val r = Api.safe { Api.get("$probed/api/status") }
            if (Api.base(context) != probed) return@launch
            reachable = r.code != -1
            if (r.code == 200) {
                Prefs.setCache(context, r.body)
                ServerWidget.refreshAll(context)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backend") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Backend URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { saveUrl() }, enabled = baseUrl.isNotBlank()) {
                            Text("Save")
                        }
                        if (saved) {
                            Spacer(Modifier.width(8.dp))
                            Text("Saved", color = OnlineGreen, style = MaterialTheme.typography.labelSmall)
                        }
                        when (reachable) {
                            null -> if (saved) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Checking…",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            true -> {
                                Spacer(Modifier.width(8.dp))
                                Text("Backend reachable", color = OnlineGreen, style = MaterialTheme.typography.labelSmall)
                            }
                            false -> {
                                Spacer(Modifier.width(8.dp))
                                Text("Backend unreachable", color = OfflineRed, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            Text(
                "Plain HTTP on your LAN is intentional (usesCleartextTraffic=true).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Widget display settings: the grid's column mode (1 or 2, default 1 —
 * one row per server) and which servers the widget shows (a multi-select
 * over the live server list, default all). A change persists to [Prefs]
 * and re-renders the widget immediately: a fresh status fetch when the
 * backend answers (so the new selection renders on fresh data, like the
 * Backend URL save does), then a render from whatever cache is on disk.
 * Stale selections (a server removed elsewhere) are dropped silently by
 * the widget at render time; this pane just lists the live servers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WidgetScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var twoColumn by remember { mutableStateOf(Prefs.widgetColumns(context) == WIDGET_COLUMNS_2) }
    // null = unset = "show all" (the default).
    var selectedIds by remember { mutableStateOf(Prefs.widgetSelectedServerIds(context)) }
    var servers by remember { mutableStateOf<List<SrvEntry>?>(null) }
    var message by remember { mutableStateOf("") }

    fun applyAndRefresh() {
        scope.launch {
            val r = Api.safe { Api.get("${Api.base(context)}/api/status") }
            if (r.code == 200) Prefs.setCache(context, r.body)
            ServerWidget.refreshAll(context)
        }
    }

    fun loadServers() {
        scope.launch {
            val result = Api.safe { Api.get("${Api.base(context)}/api/servers") }
            if (result.code != 200) {
                message = "Cannot load servers (${friendlyError(result.body)})"
                return@launch
            }
            runCatching { parseServerArray(result.body) }
                .onSuccess {
                    servers = it
                    message = ""
                }
                .onFailure {
                    servers = null
                    message = "Cannot load servers (invalid server list)"
                }
        }
    }

    LaunchedEffect(Unit) { loadServers() }

    // Check state: the stored selection, or every live server while unset
    // (the "show all" default).
    fun isChecked(id: Int): Boolean =
        (selectedIds ?: servers?.map { it.id }?.toSet() ?: emptySet()).contains(id)

    fun toggleServer(id: Int) {
        val current = (selectedIds ?: servers?.map { it.id }?.toSet() ?: emptySet()).toMutableSet()
        if (!current.remove(id)) current.add(id)
        selectedIds = current.toSet()
        Prefs.setWidgetSelectedServerIds(context, current)
        applyAndRefresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Widget") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ---- layout mode ----
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Two-column grid", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "How the server cells are laid out: two columns show dot + name pairs per row; one column shows one row per server.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = twoColumn,
                            onCheckedChange = {
                                twoColumn = it
                                Prefs.setWidgetColumns(context, if (it) WIDGET_COLUMNS_2 else WIDGET_COLUMNS_1)
                                applyAndRefresh()
                            },
                            modifier = Modifier.semantics { contentDescription = "Two-column grid" },
                        )
                    }
                }
            }
            // ---- which servers to show ----
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Servers to show", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "The servers the widget lists (default: all).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = {
                            selectedIds = null
                            Prefs.clearWidgetSelectedServerIds(context)
                            applyAndRefresh()
                        }, enabled = servers != null) { Text("All") }
                        TextButton(onClick = {
                            selectedIds = emptySet()
                            Prefs.setWidgetSelectedServerIds(context, emptySet())
                            applyAndRefresh()
                        }, enabled = servers != null) { Text("None") }
                    }
                    when {
                        servers == null && message.isEmpty() -> Text(
                            "Loading servers…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        message.isNotEmpty() -> Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        servers!!.isEmpty() -> Text(
                            "No servers configured — the widget will show no servers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> servers!!.forEach { s ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = isChecked(s.id),
                                    onCheckedChange = { toggleServer(s.id) },
                                    modifier = Modifier.semantics { contentDescription = "Show ${s.name} in widget" },
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(s.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        s.ip,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Server list with Add / Edit / Delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Int, SrvEntry) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var servers by remember { mutableStateOf<List<SrvEntry>>(emptyList()) }
    var message by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<SrvEntry?>(null) }
    // Measured row heights (px) drive the drag threshold, so a full row of
    // vertical drag moves exactly one slot.
    val rowHeights = remember { HashMap<Int, Int>() }
    // id of the row currently being dragged (0 = none).
    var draggingId by remember { mutableStateOf(0) }

    fun loadServers() {
        scope.launch {
            val result = Api.safe { Api.get("${Api.base(context)}/api/servers") }
            if (result.code != 200) {
                message = "Cannot load servers (${friendlyError(result.body)})"
                return@launch
            }
            runCatching { parseServerArray(result.body) }
                .onSuccess {
                    servers = it
                    message = ""
                }
                .onFailure {
                    message = "Cannot load servers (invalid server list)"
                }
        }
    }

    LaunchedEffect(Unit) { loadServers() }

    fun deleteServer(s: SrvEntry) {
        scope.launch {
            val result = Api.safe { Api.delete("${Api.base(context)}/api/servers/${s.id}") }
            message = if (result.code in 200..299) "Server deleted." else "Delete failed: ${friendlyError(result.body)}"
            loadServers()
        }
    }

    // Persist the current (possibly drag-reordered) order to the backend.
    fun commitOrder() {
        val order = servers.map { it.id }
        scope.launch {
            val result = Api.safe { Api.post("${Api.base(context)}/api/servers/reorder", reorderJson(order)) }
            message = if (result.code in 200..299) "" else "Reorder failed: ${friendlyError(result.body)}"
            if (result.code !in 200..299) loadServers() // roll back to server order
        }
    }

    // Moves a server one slot toward `delta` (±1); false when the move would
    // leave the list.
    fun moveServer(index: Int, delta: Int): Boolean {
        val target = index + delta
        if (index !in 0..servers.lastIndex || target !in 0..servers.lastIndex) return false
        val l = servers.toMutableList()
        val item = l.removeAt(index)
        l.add(target, item)
        servers = l
        return true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Servers") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onAdd) {
                        Icon(Icons.Default.Add, contentDescription = "Add server")
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (message.isNotEmpty()) {
                item {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (servers.isEmpty() && message.isEmpty()) {
                item {
                    Text(
                        "No servers yet — tap + to add one.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(servers, key = { it.id }) { s ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { rowHeights[s.id] = it.height },
                    elevation = if (draggingId == s.id) {
                        CardDefaults.cardElevation(defaultElevation = 8.dp)
                    } else {
                        CardDefaults.cardElevation()
                    },
                ) {
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Drag handle: reorders the list (one row per full-row
                        // of vertical drag) and commits to the backend on release.
                        Icon(
                            imageVector = Icons.Filled.DragIndicator,
                            contentDescription = "Reorder ${s.name}",
                            tint = if (draggingId == s.id) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier
                                .size(24.dp)
                                .pointerInput(s.id) {
                                    var dragAccum = 0f
                                    var moved = false
                                    detectDragGestures(
                                        onDragStart = {
                                            draggingId = s.id
                                            dragAccum = 0f
                                            moved = false
                                        },
                                        onDragEnd = {
                                            draggingId = 0
                                            if (moved) commitOrder()
                                        },
                                        onDragCancel = {
                                            draggingId = 0
                                            if (moved) commitOrder()
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragAccum += dragAmount.y
                                            val threshold = (rowHeights[s.id] ?: 80) / 2f
                                            // Guard (instead of `return@onDrag`, whose label
                                            // doesn't resolve for suspend lambdas passed
                                            // by named argument) — skip if height unknown.
                                            if (threshold > 0f) {
                                                if (dragAccum >= threshold) {
                                                    val i = servers.indexOfFirst { it.id == s.id }
                                                    if (moveServer(i, +1)) {
                                                        dragAccum -= threshold
                                                        moved = true
                                                    } else {
                                                        dragAccum = 0f
                                                    }
                                                } else if (dragAccum <= -threshold) {
                                                    val i = servers.indexOfFirst { it.id == s.id }
                                                    if (moveServer(i, -1)) {
                                                        dragAccum += threshold
                                                        moved = true
                                                    } else {
                                                        dragAccum = 0f
                                                    }
                                                }
                                            }
                                        },
                                    )
                                },
                        )
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(s.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${s.ip}  ·  ${if (s.check == "ping") "ping" else "tcp :${s.port}"}${if (s.mac.isNotEmpty()) "  ·  ${s.mac}" else "  ·  no MAC (WOL off)"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onEdit(s.id, s) }) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit ${s.name}")
                        }
                        IconButton(onClick = { deleteTarget = s }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete ${s.name}")
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete server?") },
            text = { Text("\"${target.name}\" (${target.ip}) will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    deleteServer(target)
                }) {
                    Text("Delete", color = OfflineRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            },
        )
    }
}

/**
 * New-server / edit-server form (POST or PUT /api/servers).
 *
 * Editing an existing server also carries the destructive remove-server
 * action in a **Danger zone** section (the detail page's old Settings-card
 * button moved here): "Remove server" → "Delete server?" confirm dialog →
 * `DELETE /api/servers/:id`. On success it navigates away ([onDeleted] when
 * provided, else [onBack]); on failure the error is shown inline like the
 * form's save errors, plus a dismissible "Remove failed" dialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditServerScreen(
    server: SrvEntry?,          // null = new server
    isNew: Boolean,
    onBack: () -> Unit,
    onDeleted: (() -> Unit)? = null,   // where to go after a successful remove
    onAuthError: (() -> Unit)? = null, // session rejected mid-remove → re-auth
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(server?.name ?: "") }
    var ip by remember { mutableStateOf(server?.ip ?: "") }
    var mac by remember { mutableStateOf(server?.mac ?: "") }
    var port by remember { mutableStateOf(server?.port?.toString() ?: "22") }
    var usePing by remember { mutableStateOf(server?.check == "ping") }
    var sshUser by remember { mutableStateOf(server?.sshUser ?: "") }
    var sshKeyPath by remember { mutableStateOf(server?.sshKeyPath ?: "") }
    var sshPassword by remember { mutableStateOf(server?.sshPassword ?: "") }
    var poweroffCommand by remember { mutableStateOf(server?.poweroffCommand ?: "") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var removeConfirm by remember { mutableStateOf(false) }
    // A failed remove is also surfaced as a dialog: the dialog surface is
    // guaranteed visible even when the form's bottom (where the inline
    // message sits) is off-screen or scrolled out. Dismissing it keeps the
    // inline message.
    var removeError by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            val json = serverToJson(
                name, ip, mac, port.toIntOrNull() ?: 22, if (usePing) "ping" else "tcp",
                sshUser.trim(), sshKeyPath.trim(), sshPassword.trim(), poweroffCommand.trim(),
            )
            val result = Api.safe {
                if (isNew || server == null) {
                    Api.post("${Api.base(context)}/api/servers", json)
                } else {
                    Api.put("${Api.base(context)}/api/servers/${server.id}", json)
                }
            }
            busy = false
            if (result.code in 200..299) {
                onBack()
            } else {
                message = "Save failed: ${friendlyError(result.body)}"
            }
        }
    }

    /** Remove the server through the same endpoint the settings list uses.
     *  On success, navigate away ([onDeleted] when provided — e.g. the
     *  detail page returns to the dashboard, since the server no longer
     *  exists — else [onBack]); on failure, stay on the form and surface
     *  the error inline like the save errors, plus the "Remove failed"
     *  dialog. */
    fun removeServer() {
        val s = server ?: return
        if (busy) return
        busy = true
        scope.launch {
            val result = Api.safe { Api.delete("${Api.base(context)}/api/servers/${s.id}") }
            busy = false
            when {
                // Elvis on the REFERENCES, then one call: pick the callback
                // and invoke it (a bare `onDeleted ?: onBack()` would only
                // evaluate to a function value and never call it).
                result.code in 200..299 -> (onDeleted ?: onBack)()
                Disconnect.requiresReauth(result.code) -> onAuthError?.invoke()
                else -> {
                    val detail = friendlyError(result.body)
                    message = "Remove failed: $detail"
                    removeError = detail
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "Add server" else "Edit server") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(12.dp)
                .imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = ip,
                        onValueChange = { ip = it },
                        label = { Text("IP address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = mac,
                        onValueChange = { mac = it.uppercase() },
                        label = { Text("MAC (AA:BB:CC:DD:EE:FF, optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it.filter { c -> c.isDigit() } },
                        label = { Text("Check port (default 22)") },
                        singleLine = true,
                        enabled = !usePing,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Use ping (ICMP)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Check uptime with ICMP echo instead of a TCP port connect (the check port is ignored).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = usePing, onCheckedChange = { usePing = it })
                    }
                    OutlinedTextField(
                        value = sshUser,
                        onValueChange = { sshUser = it },
                        label = { Text("SSH user (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = sshKeyPath,
                        onValueChange = { sshKeyPath = it },
                        label = { Text("SSH key path (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = sshPassword,
                        onValueChange = { sshPassword = it },
                        label = { Text("SSH password (optional)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!isNew && server != null) {
                        Text(
                            "A stored SSH password can't be cleared through this form: saving keeps the stored password. Enter a new value to replace it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(
                        value = poweroffCommand,
                        onValueChange = { poweroffCommand = it },
                        label = { Text("Power off command (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Power off over SSH: set the SSH user plus a key path and/or password to enable it (online server) — the key is tried first; a rejected key, or a key file that fails to load, falls back to the password when one is set. The key file (if used) must exist on the machine running the backend (a path like ~/keys/polex, or /app/keys/polex inside the Docker container). Leave the user empty to disable power-off. The power off command field sets the exact command run over SSH when powering off; leave it empty for the default (sudo systemctl poweroff) — it only applies when power-off is enabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // ---- danger zone (existing servers only) ----
            if (!isNew && server != null) {
                // Tinted card, red heading and red button: the app's
                // destructive affordances are OfflineRed.
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = OfflineRed.copy(alpha = 0.08f)),
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Danger zone",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = OfflineRed,
                        )
                        Text(
                            "Removing this server deletes its configuration from the backend. This cannot be undone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = { removeConfirm = true },
                            enabled = !busy,
                            // Also tints the border, which follows contentColor.
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = OfflineRed),
                        ) {
                            Text("Remove server")
                        }
                    }
                }
            }
            if (message.isNotEmpty()) {
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(
                onClick = { submit() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (busy) "Saving…" else if (isNew) "Add server" else "Save changes")
            }
        }
    }

    // Remove confirmation dialog, same style as the server list's
    // "Delete server?" dialog; confirm calls the same DELETE endpoint.
    val removeTarget = if (removeConfirm) server else null
    removeTarget?.let { s ->
        AlertDialog(
            onDismissRequest = { removeConfirm = false },
            title = { Text("Delete server?") },
            text = { Text("\"${s.name}\" (${s.ip}) will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    removeConfirm = false
                    removeServer()
                }) {
                    Text("Delete", color = OfflineRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { removeConfirm = false }) { Text("Cancel") }
            },
        )
    }
    removeError?.let { detail ->
        AlertDialog(
            onDismissRequest = { removeError = null },
            title = { Text("Remove failed") },
            text = { Text("The server could not be removed: $detail") },
            confirmButton = {
                TextButton(onClick = { removeError = null }) { Text("OK") }
            },
        )
    }
}
