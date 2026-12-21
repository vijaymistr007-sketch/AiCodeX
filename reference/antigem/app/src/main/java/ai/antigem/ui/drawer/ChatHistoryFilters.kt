package ai.antigem.ui.drawer

import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.theme.ModernUi
import ai.antigem.ui.components.*
import ai.antigem.ui.jarvis.JarvisBotIcon
import ai.antigem.ui.teams.TeamsEmblemIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ExpandList
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

/** Only the selected names live in the heading. Logo color applies inside the agent menu. */
@Composable
internal fun ChatHistoryFilters(
    agents: List<AgentKind>,
    jarvisEnabled: Boolean,
    teamsEnabled: Boolean,
    teamsHasUnread: Boolean,
    folders: HistoryFolders,
    filter: HistoryFilter,
    onFilter: (HistoryFilter) -> Unit,
    grouped: Boolean,
    archived: Boolean,
    onToggleGrouping: () -> Unit,
    onToggleArchive: () -> Unit
) {
    val source = filter.source
    val title = when (source) {
        HistorySource.All -> L.drawer.chatHistoryDrawer.allChats
        HistorySource.Jarvis -> L.common.jarvis
        HistorySource.Teams -> L.common.teams
        is HistorySource.Agent -> source.kind.label()
    }
    val mono = ModernUi.monochromeFilters
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilterTitle(
            title, Modifier.weight(1f), primary = true,
            unread = teamsHasUnread && source != HistorySource.Teams
        ) { pick ->
            fun select(value: HistorySource) = pick { onFilter(filter.copy(source = value)) }
            ChatMenuRow(L.drawer.chatHistoryDrawer.allChats, active = source == HistorySource.All) {
                select(HistorySource.All)
            }
            agents.forEach { kind ->
                val option = HistorySource.Agent(kind)
                AgentOption(kind.label(), source == option, { select(option) }) {
                    AgentLogo(kind, Modifier.size(20.dp), monochrome = mono)
                }
            }
            if (jarvisEnabled) {
                AgentOption(L.common.jarvis, source == HistorySource.Jarvis, { select(HistorySource.Jarvis) }) {
                    JarvisBotIcon(20.dp, if (mono) ink else ai.antigem.ui.jarvis.Cyan, jarvisTint(mono))
                }
            }
            if (teamsEnabled) {
                AgentOption(L.common.teams, source == HistorySource.Teams, { select(HistorySource.Teams) }) {
                    TeamsEmblemIcon(20.dp, if (mono) ink else ai.antigem.ui.teams.TeamsAccent)
                }
            }
            ChatMenuDivider()
            ChatMenuRow(
                if (grouped) L.drawer.chatHistoryDrawer.disableWorkspaceGrouping else L.drawer.chatHistoryDrawer.groupByWorkspace,
                Icons.Outlined.FolderOpen, active = grouped
            ) { pick(onToggleGrouping) }
            ChatMenuRow(
                if (archived) L.drawer.chatHistoryDrawer.showChats else L.drawer.chatHistoryDrawer.showArchivedChats,
                Icons.Outlined.Archive, active = archived
            ) { pick(onToggleArchive) }
        }
        if (folders.labels.isNotEmpty() || filter.folder != null) {
            val label = when (val key = filter.folder) {
                null -> L.common.allProjects
                NO_FOLDER -> L.drawer.chatHistoryDrawer.general
                else -> folders.labels[key] ?: key
            }
            FilterTitle(label, Modifier.weight(1f), primary = false) { pick ->
                fun select(key: String?) = pick { onFilter(filter.copy(folder = key)) }
                ChatMenuRow(L.common.allProjects, active = filter.folder == null) { select(null) }
                if (folders.hasGeneral || teamsEnabled) {
                    ChatMenuRow(L.drawer.chatHistoryDrawer.general, active = filter.folder == NO_FOLDER) {
                        select(NO_FOLDER)
                    }
                }
                folders.menu.forEach { (key, name) ->
                    ChatMenuRow(name, active = filter.folder == key) { select(key) }
                }
            }
        }
    }
}

@Composable
private fun FilterTitle(
    title: String,
    modifier: Modifier,
    primary: Boolean,
    unread: Boolean = false,
    choices: @Composable (pick: (() -> Unit) -> Unit) -> Unit
) {
    val anchor = rememberChatAnchor()
    var open by remember(anchor) { mutableStateOf(false) }
    val feedback = LocalHapticFeedback.current
    val color = if (primary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier.chatAnchor(anchor).clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) {
                feedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                open = true
            }.heightIn(min = 48.dp).padding(horizontal = 8.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (primary) Arrangement.Start else Arrangement.End
    ) {
        Text(
            title, Modifier.weight(1f, fill = false), fontSize = if (primary) 16.sp else 14.sp,
            fontWeight = FontWeight.Medium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Icon(rememberSymbolPainter(MiuixIcons.Symbol.ExpandList), null, Modifier.padding(start = 4.dp).size(16.dp), tint = color)
        if (unread) Spacer(Modifier.size(6.dp).background(ai.antigem.ui.teams.TeamsAccent, CircleShape))
    }
    ChatDropdownMenu(
        anchor = anchor, expanded = open, kind = ChatMenuKind.History,
        horizontalAlignment = if (primary) Alignment.Start else Alignment.End,
        onDismissRequest = { open = false }
    ) {
        choices { action ->
            if (open) {
                open = false
                feedback.performHapticFeedback(HapticFeedbackType.Confirm)
                action()
            }
        }
    }
}

@Composable
private fun AgentOption(label: String, active: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().semantics { selected = active }.clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        icon()
        Text(label, Modifier.weight(1f), fontSize = 14.sp)
        if (active) Icon(Icons.Default.Check, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
    }
}


// Custom Jarvis pictures ignore the robot tint.
@Composable
internal fun jarvisTint(monochrome: Boolean): Modifier {
    if (!monochrome) return Modifier
    val grey = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    return Modifier.graphicsLayer { colorFilter = grey }
}
