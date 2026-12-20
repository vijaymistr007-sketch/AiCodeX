package com.aicode.feature.settings.presentation.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.ScrollState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.icons.feathericons.ArrowLeft
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aicode.core.theme.AppThemePreset
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.isDynamicColorSupported
import com.aicode.core.theme.semanticColors
import com.aicode.R
import com.aicode.feature.settings.data.repository.AppThemeMode
import com.aicode.feature.settings.data.repository.BackgroundSettingsRepository
import com.aicode.feature.plugin.domain.PluginPage
import com.aicode.feature.plugin.domain.PluginUiSlots
import com.aicode.feature.plugin.presentation.pluginPageIcon
import com.aicode.feature.plugin.presentation.currentLanguageTag
import compose.icons.FeatherIcons
import compose.icons.feathericons.BarChart2
import compose.icons.feathericons.Book
import compose.icons.feathericons.BookOpen
import compose.icons.feathericons.Box
import compose.icons.feathericons.Cloud
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Globe
import compose.icons.feathericons.HardDrive
import compose.icons.feathericons.Image
import compose.icons.feathericons.Info
import compose.icons.feathericons.Lock
import compose.icons.feathericons.Moon
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Package
import compose.icons.feathericons.PieChart
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Save
import compose.icons.feathericons.Server
import compose.icons.feathericons.Shield
import compose.icons.feathericons.Sliders
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.Users
import compose.icons.feathericons.X
import compose.icons.feathericons.Zap
import com.aicode.feature.onboarding.domain.OnboardingStep
import com.aicode.feature.onboarding.presentation.onboardingTarget
import com.aicode.feature.terminal.data.repository.TerminalSettings

/** 设置首页：每个分区一个可点击的二级菜单入口。 */
@Composable
internal fun SettingsMenu(
    scrollState: ScrollState,
    onBack: (() -> Unit)?,
    containerName: String?,
    proxyLabel: String,
    themeMode: AppThemeMode,
    themePresetId: String?,
    appThemePackName: String?,
    dynamicColorEnabled: Boolean,
    terminalSettings: TerminalSettings,
    currentLanguageDisplayName: String,
    backgroundImagePath: String?,
    backgroundAlpha: Float,
    onOpenTerminalSettingsSheet: () -> Unit,
    onOpenBackgroundSheet: () -> Unit,
    onOpenLanguageSheet: () -> Unit,
    onOpenManual: () -> Unit,
    onRerunOnboarding: () -> Unit,
    pluginPages: List<PluginPage>,
    onOpenPluginPage: (PluginPage) -> Unit,
    onOpen: (SettingsSection) -> Unit
) {
    val pluginLanguageTag = currentLanguageTag()
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    fun resetSearch() {
        query = ""
        focus.clearFocus()
    }
    BackHandler(enabled = onBack != null && query.isNotEmpty()) { resetSearch() }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.padding(start = if (onBack == null) Spacing.lg else Spacing.sm, end = Spacing.lg)
                .padding(vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) {
                IconButton(onClick = { if (query.isEmpty()) onBack() else resetSearch() }) {
                    Icon(FeatherIcons.ArrowLeft, stringResource(R.string.common_back))
                }
            }
            ModelSearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(R.string.cx_home_search),
                containerColor = MaterialTheme.semanticColors.cardSurface,
                trailing = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(FeatherIcons.X, stringResource(R.string.chat_search_clear))
                        }
                    }
                }
            )
        }
        if (query.isNotBlank()) {
            key(query.trim()) {
                SettingsMenuResults(query.trim(), pluginPages, pluginLanguageTag,
                    { focus.clearFocus(); onOpenPluginPage(it) }, { focus.clearFocus(); onOpen(it) },
                    { focus.clearFocus(); onOpenTerminalSettingsSheet() },
                    { focus.clearFocus(); onOpenBackgroundSheet() },
                    { focus.clearFocus(); onOpenLanguageSheet() },
                    { focus.clearFocus(); onOpenManual() }, { focus.clearFocus(); onRerunOnboarding() })
            }
        } else {
            SettingsMenuBody(scrollState, containerName, proxyLabel, themeMode, themePresetId, appThemePackName,
                dynamicColorEnabled, terminalSettings, currentLanguageDisplayName, backgroundImagePath, backgroundAlpha,
                onOpenTerminalSettingsSheet, onOpenBackgroundSheet, onOpenLanguageSheet, onOpenManual,
                onRerunOnboarding, pluginPages, onOpenPluginPage, onOpen, pluginLanguageTag)
        }
    }
}

@Composable
private fun SettingsMenuBody(
    scrollState: ScrollState,
    containerName: String?,
    proxyLabel: String,
    themeMode: AppThemeMode,
    themePresetId: String?,
    appThemePackName: String?,
    dynamicColorEnabled: Boolean,
    terminalSettings: TerminalSettings,
    currentLanguageDisplayName: String,
    backgroundImagePath: String?,
    backgroundAlpha: Float,
    onOpenTerminalSettingsSheet: () -> Unit,
    onOpenBackgroundSheet: () -> Unit,
    onOpenLanguageSheet: () -> Unit,
    onOpenManual: () -> Unit,
    onRerunOnboarding: () -> Unit,
    pluginPages: List<PluginPage>,
    onOpenPluginPage: (PluginPage) -> Unit,
    onOpen: (SettingsSection) -> Unit,
    pluginLanguageTag: String
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl)
    ) {
        CodexOverview(onOpen = { onOpen(SettingsSection.AgentEngine) })
        // ── 通用设置 ──
        SettingsGroupHeader(text = stringResource(R.string.settings_category_general))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Moon,
                iconKey = "settings.appearance",
                title = stringResource(SettingsSection.Appearance.titleRes),
                onClick = { onOpen(SettingsSection.Appearance) },
                trailing = {
                    val colorLabel = if (dynamicColorEnabled && isDynamicColorSupported) {
                        stringResource(R.string.theme_dynamic_color)
                    } else {
                        appThemePackName ?: stringResource(AppThemePreset.findById(themePresetId).nameRes)
                    }
                    HomeValue("${stringResource(themeMode.labelRes)} · $colorLabel")
                }
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.Globe, stringResource(R.string.settings_language), onOpenLanguageSheet,
                trailing = { HomeValue(currentLanguageDisplayName) }, iconKey = "settings.language")
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.Image,
                iconKey = "settings.background",
                title = stringResource(R.string.settings_background_image),
                onClick = onOpenBackgroundSheet,
                trailing = {
                    Text(
                        text = if (backgroundImagePath != null) "${BackgroundSettingsRepository.alphaToSlider(backgroundAlpha).toInt()}%"
                        else stringResource(R.string.settings_background_image_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.Sliders, stringResource(SettingsSection.General.titleRes),
                { onOpen(SettingsSection.General) }, iconKey = "settings.general")
            PluginSettingsRows(pluginPages, PluginUiSlots.SETTINGS_GENERAL, pluginLanguageTag, onOpenPluginPage)
        }

        // ── 运行环境 ──
        SettingsGroupHeader(text = stringResource(R.string.settings_category_environment))
        SettingsGroup {
            SettingsRow(FeatherIcons.Terminal, stringResource(R.string.terminal_settings_title), onOpenTerminalSettingsSheet,
                trailing = { HomeValue(terminalSettings.packThemeName ?: stringResource(terminalSettings.theme.nameRes)) },
                iconKey = "settings.terminal")
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.Box,
                trailing = { if (!containerName.isNullOrBlank()) HomeValue(containerName) },
                iconKey = "settings.container",
                title = stringResource(SettingsSection.Container.titleRes),
                onClick = { onOpen(SettingsSection.Container) }
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.Globe,
                iconKey = "settings.proxy",
                trailing = { HomeValue(proxyLabel) },
                title = stringResource(SettingsSection.Proxy.titleRes),
                onClick = { onOpen(SettingsSection.Proxy) }
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.Server,
                iconKey = "settings.remoteServers",
                title = stringResource(SettingsSection.RemoteServers.titleRes),
                onClick = { onOpen(SettingsSection.RemoteServers) }
            )
            PluginSettingsRows(pluginPages, PluginUiSlots.SETTINGS_ENVIRONMENT, pluginLanguageTag, onOpenPluginPage)
        }

        SettingsGroupHeader(text = stringResource(R.string.settings_category_ai))
        SettingsGroup {
            SettingsRow(FeatherIcons.Package, stringResource(SettingsSection.Plugins.titleRes),
                { onOpen(SettingsSection.Plugins) }, iconKey = "settings.plugins",
                trailing = { HomeValue(stringResource(R.string.common_beta)) })
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.Globe, stringResource(R.string.settings_mcp), { onOpen(SettingsSection.Mcp) })
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.BookOpen, stringResource(R.string.settings_skills), { onOpen(SettingsSection.Skills) })
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.Cpu, stringResource(R.string.settings_subagents), { onOpen(SettingsSection.Subagents) })
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.FileText, stringResource(R.string.settings_codex_prompt), { onOpen(SettingsSection.CodexPrompt) })
            PluginSettingsRows(pluginPages, PluginUiSlots.SETTINGS_AI, pluginLanguageTag, onOpenPluginPage)
        }

        // ── 权限与后台 ──
        SettingsGroupHeader(text = stringResource(R.string.settings_category_permissions))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Lock,
                iconKey = "settings.permissions",
                title = stringResource(SettingsSection.Permissions.titleRes),
                onClick = { onOpen(SettingsSection.Permissions) }
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.Shield,
                iconKey = "settings.appPermissions",
                title = stringResource(SettingsSection.AppPermissions.titleRes),
                onClick = { onOpen(SettingsSection.AppPermissions) }
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.RefreshCw,
                iconKey = "settings.backgroundRun",
                title = stringResource(SettingsSection.BackgroundRun.titleRes),
                onClick = { onOpen(SettingsSection.BackgroundRun) }
            )
            PluginSettingsRows(pluginPages, PluginUiSlots.SETTINGS_PERMISSIONS, pluginLanguageTag, onOpenPluginPage)
        }

        // ── 数据与诊断 ──
        SettingsGroupHeader(text = stringResource(R.string.settings_category_data))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.MessageSquare,
                iconKey = "settings.sessionManagement",
                title = stringResource(SettingsSection.SessionManagement.titleRes),
                onClick = { onOpen(SettingsSection.SessionManagement) }
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.PieChart,
                iconKey = "settings.storage",
                title = stringResource(SettingsSection.Storage.titleRes),
                onClick = { onOpen(SettingsSection.Storage) }
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.Save,
                iconKey = "settings.backup",
                title = stringResource(SettingsSection.Backup.titleRes),
                onClick = { onOpen(SettingsSection.Backup) }
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.FileText,
                iconKey = "settings.log",
                title = stringResource(SettingsSection.Log.titleRes),
                onClick = { onOpen(SettingsSection.Log) }
            )
            PluginSettingsRows(pluginPages, PluginUiSlots.SETTINGS_DATA, pluginLanguageTag, onOpenPluginPage)
        }

        // ── 帮助与关于 ──
        SettingsGroupHeader(text = stringResource(R.string.settings_category_help))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.BookOpen,
                iconKey = "settings.userGuide",
                title = stringResource(R.string.settings_user_guide),
                onClick = onOpenManual
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.Zap,
                iconKey = "settings.onboarding",
                title = stringResource(R.string.settings_rerun_onboarding),
                onClick = onRerunOnboarding
            )
            SettingsDivider(insetForIcon = true)
            SettingsRow(
                icon = FeatherIcons.Info,
                iconKey = "settings.about",
                title = stringResource(SettingsSection.About.titleRes),
                onClick = { onOpen(SettingsSection.About) }
            )
            PluginSettingsRows(pluginPages, PluginUiSlots.SETTINGS_HELP, pluginLanguageTag, onOpenPluginPage)
        }
    }

}

@Composable
private fun HomeValue(value: String) {
    Text(value, modifier = Modifier.widthIn(max = 108.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.semanticColors.subtleText)
}

/** 插件槽位入口行：按槽位追加到对应分组末尾。 */
@Composable
private fun PluginSettingsRows(
    pages: List<PluginPage>,
    slot: String,
    languageTag: String,
    onOpen: (PluginPage) -> Unit
) {
    pages.filter { it.slot == slot }.forEach { page ->
        SettingsDivider(insetForIcon = true)
        SettingsRow(
            icon = pluginPageIcon(page.icon),
            title = page.title.resolve(languageTag),
            onClick = { onOpen(page) }
        )
    }
}
