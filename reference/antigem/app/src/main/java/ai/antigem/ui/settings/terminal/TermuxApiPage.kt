package ai.antigem.ui.settings.terminal

import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.i18n.L
import ai.antigem.ui.settings.*
import ai.antigem.ui.settings.SettingsSection.*
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.connections.ConnectionCard
import ai.antigem.ui.settings.connections.ConnectionColumn
import ai.antigem.ui.settings.home.DirectoryLinks
import ai.antigem.ui.settings.search.SearchableSetting
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ai.antigem.data.local.LocalEnvironmentManager as Env
import ai.antigem.data.local.TermuxApiInstall
import ai.antigem.ui.settings.chroot.ChrootRadioRow
import ai.antigem.ui.settings.search.searchDependency
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun TermuxSupport(open: (SettingsSection) -> Unit) {
    val app = LocalContext.current.applicationContext
    var provider by remember { mutableStateOf<String?>(null) }
    if (setupForeground()) LaunchedEffect(app) {
        provider = withContext(Dispatchers.IO) { Env.getTermuxApiProvider(app) }
    }
    ConnectionColumn {
        DirectoryLinks(TERMUX_API to Icons.Outlined.Api, X11_DESKTOP to Icons.Outlined.DesktopWindows, open = open)
        ConnectionCard {
            Text(L.settings.terminal.handler(when (provider) {
                null -> L.common.loading
                Env.TERMUX_API_PROVIDER_EXTERNAL -> L.settings.dialog.antigemsTermuxApiApp
                else -> L.common.builtIn
            }))
        }
    }
}

private data class Availability(val provider: String, val environment: Boolean, val commands: Boolean, val app: Boolean)

@Composable
internal fun DownloadLink(label: String, url: String) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    Column {
        TextButton({
            failed = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.isFailure
        }) { Text(label) }
        if (failed) {
            Text(L.settings.terminal.browserFailed, color = MaterialTheme.colorScheme.error)
            androidx.compose.foundation.text.selection.SelectionContainer { Text(url) }
        }
    }
}

@Composable
internal fun TermuxApiPage(open: (SettingsSection) -> Unit) {
    val app = LocalContext.current.applicationContext
    val output by TermuxApiInstall.state.collectAsState()
    val active = setupForeground()
    var status by remember { mutableStateOf<Availability?>(null) }
    var changing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (active && !changing) LaunchedEffect(app, output.running) {
        while (true) {
            val previous = status
            status = withContext(Dispatchers.IO) {
                val current = Availability(Env.getTermuxApiProvider(app), Env.isTermuxInstalled(app),
                    Env.isTermuxApiPackageInstalled(app), Env.isTermuxApiAppInstalled(app))
                if (!output.running && current.environment &&
                    (previous?.app != current.app || previous?.commands != current.commands)) {
                    Env.ensureTermuxApiDispatcher(app)
                }
                current
            }
            delay(2000)
        }
    }
    val view = LocalView.current
    if (active && output.running) DisposableEffect(view) {
        val before = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }
    val available = status
    if (available == null) {
        ConnectionColumn { SettingsCardRow { SettingsStatus(SettingsState.Busy, L.common.checking) } }
        return
    }
    fun choose(value: String) {
        if (changing || available.provider == value) return
        changing = true
        scope.launch {
            try {
                val actual = withContext(Dispatchers.IO) {
                    Env.setTermuxApiProvider(app, value)
                    Env.getTermuxApiProvider(app)
                }
                status = available.copy(provider = actual)
                failed = value != actual
            } finally { changing = false }
        }
    }
    val api = Env.termuxApiAppPackage(app)
    val external = available.provider == Env.TERMUX_API_PROVIDER_EXTERNAL
    var hidden by rememberSaveable(output.run) { mutableStateOf(false) }
    searchDependency(!available.environment || available.commands || output.running, "settings.shell.apiPackage", L.settings.shell.apiPackage) {
        it == "settings.dialog.installTermuxApi"
    }
    searchDependency(available.app, "settings.terminal.companion", L.settings.terminal.companion) {
        it == "settings.dialog.getTheApp"
    }
    ConnectionColumn {
        ConnectionCard {
            Hint(L.settings.dialog.whoHandlesTheTermuxCommandsTermux)
            Column(Modifier.selectableGroup()) {
                SearchableSetting(SettingsSection.TERMUX_API, L.common.builtIn,
                    hint = L.settings.dialog.antigemHandlesClipboardToastTorch, keywords = "handler commands clipboard torch") {
                    ChrootRadioRow(L.common.builtIn, L.settings.dialog.antigemHandlesClipboardToastTorch,
                        !external, !changing) { choose(Env.TERMUX_API_PROVIDER_BUILTIN) }
                }
                SettingsRule(0.dp)
                SearchableSetting(SettingsSection.TERMUX_API, L.settings.dialog.antigemsTermuxApiApp, keywords = "companion handler external") {
                    ChrootRadioRow(L.settings.dialog.antigemsTermuxApiApp, L.settings.shell.apiCommands(api),
                        external, !changing && (available.app || external)) { choose(Env.TERMUX_API_PROVIDER_EXTERNAL) }
                }
            }
            if (changing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) Text(L.settings.terminal.writeFailed, color = MaterialTheme.colorScheme.error)
            if (!available.app) Text(if (external) L.settings.dialog.theAppIsntInstalledTermuxCommands else L.settings.shell.installFirst,
                color = if (external) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ConnectionCard {
            SearchableSetting(SettingsSection.TERMUX_API, L.settings.shell.apiPackage, keywords = "commands terminal pkg") {
                Text(L.settings.shell.apiPackage, style = MaterialTheme.typography.titleMedium)
            }
            Text(if (available.commands) L.common.installed else L.common.notInstalled)
            Hint(L.settings.dialog.theTermuxCommandsInTheTerminal)
            if (!available.environment) Hint(L.settings.dialog.installTheLocalEnvironmentFirst)
            else if (!available.commands && !output.running) {
                SearchableSetting(SettingsSection.TERMUX_API, L.settings.dialog.installTermuxApi) {
                    Button({ TermuxApiInstall.start(app) }) { Text(L.settings.dialog.installTermuxApi) }
                }
            }
        }
        if (!available.environment) DirectoryLinks(SERVERS to Icons.Outlined.Dns, open = open)
        SetupOutput(L.settings.shell.apiPackage, output.run, output.running, L.settings.dialog.executingInTerminalEnvironment,
            output.lines, output.result, output.error, TermuxApiInstall::dismiss, output.stopping, TermuxApiInstall::stop,
            hidden = hidden, setHidden = { hidden = it })
        ConnectionCard {
            SearchableSetting(SettingsSection.TERMUX_API, L.settings.terminal.companion) {
                Text(L.settings.terminal.companion, style = MaterialTheme.typography.titleMedium)
            }
            Text(if (available.app) L.common.installed else L.common.notInstalled)
            Hint(L.settings.shell.apiPermissions(api))
            if (!available.app) SearchableSetting(SettingsSection.TERMUX_API, L.settings.dialog.getTheApp) {
                DownloadLink(L.settings.dialog.getTheApp, "https://github.com/antigem/termux-api/releases")
            }
        }
    }
}
