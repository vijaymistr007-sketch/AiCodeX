package com.aicode.feature.agent.presentation.component

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.feature.agent.domain.codex.CodexBackend.CompactTarget
import com.aicode.feature.agent.presentation.AIAgentViewModel
import com.aicode.feature.settings.presentation.SessionTerminal
import com.aicode.feature.settings.presentation.TerminalPage
import com.aicode.feature.settings.presentation.commandTerminal
import com.aicode.feature.settings.presentation.component.TerminalDialog
import kotlinx.coroutines.launch

internal data class CommandTerminalHost(val owner: String?, val target: CompactTarget, val model: AIAgentViewModel)
internal val LocalCommandTerminal = compositionLocalOf<CommandTerminalHost?> { null }

@Composable
internal fun CommandTerminalButton(id: String, args: String?, output: String?) {
    val host = LocalCommandTerminal.current ?: return
    val running by host.model.runningTool.collectAsStateWithLifecycle()
    val effectiveArgs = running.firstOrNull { it.messageId == id }?.toolArgs?.takeIf { it.isNotBlank() } ?: args
    val parsed = remember(host, effectiveArgs) { commandTerminal(host.owner, host.target, effectiveArgs) } ?: return
    key(id, host, parsed) {
        var link by remember { mutableStateOf(parsed) }
        var open by remember { mutableStateOf(false) }
        TextButton(onClick = { open = true }) { Text("后台终端 · ${link.processId}") }
        if (open) {
            val scope = rememberCoroutineScope()
            var page by remember { mutableStateOf(TerminalPage(link.terminalTarget, loading = true)) }
            suspend fun load(stop: SessionTerminal?) {
                val result = host.model.commandTerminals(link, stop)
                if (link.original == null) {
                    val original = result.rows.singleOrNull { link.matches(result, it) }
                    if (original != null) link = link.copy(original = original)
                }
                page = result
            }
            LaunchedEffect(Unit) { load(null) }
            fun refresh(stop: SessionTerminal?) {
                if (page.loading || (stop != null && !link.matches(page, stop))) return
                page = TerminalPage(link.terminalTarget, loading = true)
                scope.launch { load(stop) }
            }
            TerminalDialog(page, page.loading, { open = false }, ::refresh, link, output)
        }
    }
}
