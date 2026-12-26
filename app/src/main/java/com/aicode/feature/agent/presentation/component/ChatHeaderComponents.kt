package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.ThemeIcon
import com.aicode.core.theme.ThemeIconRole
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.BetaBuildBadge
import com.aicode.feature.agent.domain.model.AgentMode
import com.aicode.feature.onboarding.domain.OnboardingStep
import com.aicode.feature.onboarding.presentation.onboardingTarget
import com.aicode.feature.plugin.domain.PluginUiEntry
import com.aicode.feature.plugin.domain.PluginUiEntryKind
import com.aicode.feature.plugin.presentation.pluginPageIcon
import com.aicode.feature.settings.presentation.component.ModelLogoIcon
import compose.icons.FeatherIcons
import compose.icons.feathericons.AlertCircle
import compose.icons.feathericons.Check
import compose.icons.feathericons.CheckSquare
import compose.icons.feathericons.MoreHorizontal
import compose.icons.feathericons.Folder
import compose.icons.feathericons.GitBranch
import compose.icons.feathericons.Info
import compose.icons.feathericons.Lock
import compose.icons.feathericons.Menu
import compose.icons.feathericons.MoreVertical
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Terminal

/** Codex 风格等宽字体：用于模型名、空状态标签等。 */
private val CodexMono = FontFamily(Font(R.font.jetbrains_mono_nl))

@Composable
internal fun ChatHeader(
    sessionTitle: String,
    inputTokens: Int,
    outputTokens: Int,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onNavigateToTerminal: () -> Unit,
    onNavigateToGit: () -> Unit,
    onEnterTouchLock: () -> Unit = {},
    currentMode: AgentMode,
    onToggleMode: (AgentMode) -> Unit,
    connectionState: com.aicode.feature.agent.domain.container.ConnectionState? = null,
    onReconnect: (() -> Unit)? = null,
    showMenuButton: Boolean = true,
    terminalActive: Boolean = false,
    gitActive: Boolean = false,
    pluginEntries: List<PluginUiEntry> = emptyList(),
    pluginLanguageTag: String = "zh-CN",
    onPluginEntry: (PluginUiEntry) -> Unit = {}
) {
    Surface(
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                // 大屏常驻侧栏时这个按钮不再隐藏，而是切换侧栏展开 / 收起——平板用户也需要一屏纯对话。
                if (showMenuButton) {
                    Surface(
                        color = Color.Transparent
                    ) {
                        IconButton(
                            onClick = onOpenDrawer,
                            modifier = Modifier
                                .size(40.dp)
                                .onboardingTarget(OnboardingStep.OPEN_SIDEBAR)
                        ) {
                            ThemeIcon(
                                key = "chat.menu",
                                imageVector = FeatherIcons.Menu,
                                contentDescription = stringResource(R.string.chat_open_sidebar),
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.width(40.dp))
                }
                Box(Modifier.widthIn(min = 40.dp), contentAlignment = Alignment.Center) {
                    BetaBuildBadge()
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val brand = stringResource(R.string.app_name)
                        Text(brand.dropLast(1), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(brand.takeLast(1), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.semanticColors.success)
                    }
                    Text(sessionTitle, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onNewChat, modifier = Modifier.size(40.dp)) {
                    ThemeIcon(
                        key = "chat.new",
                        imageVector = FeatherIcons.Plus,
                        contentDescription = stringResource(R.string.chat_new_session),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp).border(1.dp, MaterialTheme.colorScheme.onSurface, CircleShape).padding(Spacing.xs)
                    )
                }
                WorkbenchMenuButton(
                    terminalActive = terminalActive,
                    gitActive = gitActive,
                    onNavigateToTerminal = onNavigateToTerminal,
                    onNavigateToGit = onNavigateToGit,
                    onEnterTouchLock = onEnterTouchLock,
                    pluginEntries = pluginEntries,
                    pluginLanguageTag = pluginLanguageTag,
                    onPluginEntry = onPluginEntry
                )
            }
            // 远程模式：左边 SSH 连接状态，右边 token 累计统计
            if (connectionState != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ConnectionIndicator(state = connectionState, onReconnect = onReconnect)
                    TokenStats(
                        inputTokens = inputTokens,
                        outputTokens = outputTokens
                    )
                }
            }

        }
    }
}

/** 顶栏工作台菜单：编辑器 / 终端 / Git 与插件槽位共用同一个溢出入口，避免顶栏继续挤图标。 */
@Composable
private fun WorkbenchMenuButton(
    terminalActive: Boolean,
    gitActive: Boolean,
    onNavigateToTerminal: () -> Unit,
    onNavigateToGit: () -> Unit,
    onEnterTouchLock: () -> Unit,
    pluginEntries: List<PluginUiEntry>,
    pluginLanguageTag: String,
    onPluginEntry: (PluginUiEntry) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = FeatherIcons.MoreHorizontal,
                contentDescription = stringResource(R.string.common_more),
                tint = if (terminalActive || gitActive) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            WorkbenchMenuItem(
                iconKey = "navigation.terminal",
                icon = FeatherIcons.Terminal,
                label = stringResource(R.string.terminal_title),
                active = terminalActive,
                onClick = {
                    expanded = false
                    onNavigateToTerminal()
                }
            )
            WorkbenchMenuItem(
                iconKey = "navigation.git",
                icon = FeatherIcons.GitBranch,
                label = stringResource(R.string.git_title),
                active = gitActive,
                onClick = {
                    expanded = false
                    onNavigateToGit()
                }
            )
            WorkbenchMenuItem(
                iconKey = "chat.touchLock",
                icon = FeatherIcons.Lock,
                label = stringResource(R.string.chat_touch_lock),
                active = false,
                onClick = {
                    expanded = false
                    onEnterTouchLock()
                }
            )
            if (pluginEntries.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.xs))
                pluginEntries.forEach { entry ->
                    DropdownMenuItem(
                        text = { Text(entry.title.resolve(pluginLanguageTag)) },
                        leadingIcon = {
                            Icon(
                                pluginPageIcon(entry.icon),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = {
                            expanded = false
                            onPluginEntry(entry)
                        }
                    )
                }
            }
        }
    }
}

/** 菜单项尾部用勾表示右栏已打开，替代原先顶栏按钮的高亮。 */
@Composable
private fun WorkbenchMenuItem(
    iconKey: String,
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = {
            ThemeIcon(
                key = iconKey,
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.secondary
            )
        },
        trailingIcon = if (active) {
            {
                Icon(
                    FeatherIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        } else {
            null
        },
        enabled = enabled,
        onClick = onClick
    )
}

@Composable
private fun ConnectionIndicator(
    state: com.aicode.feature.agent.domain.container.ConnectionState,
    onReconnect: (() -> Unit)?
) {
    val (dotColor, text) = when (state) {
        com.aicode.feature.agent.domain.container.ConnectionState.CONNECTED ->
            MaterialTheme.colorScheme.primary to stringResource(R.string.chat_ssh_connected)
        com.aicode.feature.agent.domain.container.ConnectionState.CONNECTING ->
            MaterialTheme.colorScheme.tertiary to stringResource(R.string.chat_ssh_connecting)
        com.aicode.feature.agent.domain.container.ConnectionState.FAILED ->
            MaterialTheme.colorScheme.error to stringResource(R.string.chat_ssh_failed)
        com.aicode.feature.agent.domain.container.ConnectionState.DISCONNECTED ->
            MaterialTheme.colorScheme.outline to stringResource(R.string.chat_ssh_disconnected)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (state == com.aicode.feature.agent.domain.container.ConnectionState.FAILED && onReconnect != null) {
            TextButton(
                onClick = onReconnect,
                modifier = Modifier.height(24.dp),
                contentPadding = PaddingValues(horizontal = Spacing.xs)
            ) {
                Text(
                    text = stringResource(R.string.chat_ssh_reconnect),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun TokenStats(inputTokens: Int, outputTokens: Int) {
    val inStr = formatTokenCount(inputTokens.toLong())
    val outStr = formatTokenCount(outputTokens.toLong())
    Text(
        text = "↑$inStr ↓$outStr",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun RemoteConnectingPlaceholder(
    state: com.aicode.feature.agent.domain.container.ConnectionState
) {
    val text = when (state) {
        com.aicode.feature.agent.domain.container.ConnectionState.CONNECTING -> stringResource(R.string.chat_connecting_remote)
        com.aicode.feature.agent.domain.container.ConnectionState.FAILED -> stringResource(R.string.chat_remote_connect_failed)
        com.aicode.feature.agent.domain.container.ConnectionState.DISCONNECTED -> stringResource(R.string.chat_no_remote_connection)
        com.aicode.feature.agent.domain.container.ConnectionState.CONNECTED -> ""
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            if (state == com.aicode.feature.agent.domain.container.ConnectionState.CONNECTING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun WelcomeState(
    bottomReserve: Dp,
    pluginEntries: List<PluginUiEntry> = emptyList(),
    languageTag: String = "zh-CN",
    workspacePicker: (@Composable () -> Unit)? = null,
    onQuickPrompt: (String) -> Unit = {},
    onPluginEntry: (PluginUiEntry) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val promptProject = stringResource(R.string.chat_quick_prompt_project)
    val promptBug = stringResource(R.string.chat_quick_prompt_bug)
    val promptTest = stringResource(R.string.chat_quick_prompt_test)
    val promptDiff = stringResource(R.string.chat_quick_prompt_diff)
    BoxWithConstraints(
        modifier = modifier.padding(bottom = bottomReserve).padding(horizontal = Spacing.lg),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(vertical = Spacing.lg)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(Radius.xl))
                    .background(MaterialTheme.colorScheme.onSurface),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = ">_",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = CodexMono,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.surface
                )
            }
            Spacer(Modifier.height(Spacing.md))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val brand = stringResource(R.string.app_name)
                Text(brand.dropLast(1), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(brand.takeLast(1), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.semanticColors.success)
            }
            if (workspacePicker != null) {
                Spacer(Modifier.height(Spacing.xs))
                workspacePicker()
            }
            Spacer(Modifier.height(Spacing.xl))
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                QuickCard(
                        modifier = Modifier.fillMaxWidth(),
                        icon = FeatherIcons.Folder,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = stringResource(R.string.chat_quick_project_title),
                        desc = stringResource(R.string.chat_quick_project_desc),
                        onClick = { onQuickPrompt(promptProject) }
                    )
                QuickCard(
                        modifier = Modifier.fillMaxWidth(),
                        icon = FeatherIcons.AlertCircle,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = stringResource(R.string.chat_quick_bug_title),
                        desc = stringResource(R.string.chat_quick_bug_desc),
                        onClick = { onQuickPrompt(promptBug) }
                    )
                QuickCard(
                        modifier = Modifier.fillMaxWidth(),
                        icon = FeatherIcons.CheckSquare,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = stringResource(R.string.chat_quick_test_title),
                        desc = stringResource(R.string.chat_quick_test_desc),
                        onClick = { onQuickPrompt(promptTest) }
                    )
                QuickCard(
                        modifier = Modifier.fillMaxWidth(),
                        icon = FeatherIcons.GitBranch,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = stringResource(R.string.chat_quick_diff_title),
                        desc = stringResource(R.string.chat_quick_diff_desc),
                        onClick = { onQuickPrompt(promptDiff) }
                    )
            }
            Spacer(Modifier.height(Spacing.lg))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                Icon(
                    FeatherIcons.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.chat_quick_tip),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            if (pluginEntries.isNotEmpty()) {
                Spacer(Modifier.height(Spacing.lg))
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    pluginEntries.take(3).forEach { entry ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(Radius.sm),
                            modifier = Modifier.widthIn(max = 360.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .clickable { onPluginEntry(entry) }
                                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                            ) {
                                Icon(
                                    pluginPageIcon(entry.icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = entry.title.resolve(languageTag),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (entry.kind == PluginUiEntryKind.ACTION) {
                                    Text(
                                        text = stringResource(R.string.plugins_entry_action),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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

@Composable
private fun WelcomeOption(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun QuickCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    iconTint: Color,
    title: String,
    desc: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(Radius.mdLarge),
        color = MaterialTheme.semanticColors.cardSurface,
        shadowElevation = ChatStyle.cardElevation
    ) {
        Row(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp)
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
