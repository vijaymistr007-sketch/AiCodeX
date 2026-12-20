package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.feature.plugin.domain.PluginPage
import com.aicode.feature.plugin.domain.PluginUiSlots

@Composable
internal fun SettingsMenuResults(
    query: String,
    pages: List<PluginPage>,
    language: String,
    openPage: (PluginPage) -> Unit,
    open: (SettingsSection) -> Unit,
    terminal: () -> Unit,
    background: () -> Unit,
    languageSheet: () -> Unit,
    manual: () -> Unit
) {
    val rows = mutableListOf<Pair<String, () -> Unit>>()
    fun add(title: String, keywords: String = "", action: () -> Unit) {
        if (title.contains(query, true) || keywords.contains(query, true)) rows.add(title to action)
    }
    for (section in SettingsSection.entries) {
        val keywords = when (section) {
            SettingsSection.Menu, SettingsSection.PluginDetail, SettingsSection.PluginStoreDetail,
            SettingsSection.PluginDevDetail, SettingsSection.PluginPage, SettingsSection.SessionDetail,
            SettingsSection.Document -> continue
            SettingsSection.AgentEngine -> listOf(R.string.cx_models, R.string.settings_codex_effort,
                R.string.cx_show_summary, R.string.settings_auto_expand_reasoning, R.string.cx_runtime,
                R.string.cx_compaction, R.string.cx_goal_budget, R.string.settings_max_network_retries,
                R.string.cx_config_features, R.string.cx_config_import, R.string.cx_config_history)
            SettingsSection.General -> listOf(R.string.settings_startup_session, R.string.settings_enter_to_send,
                R.string.settings_delete_external_workspace_sessions, R.string.settings_subagent_max_running,
                R.string.settings_sftp_channel_limit)
            SettingsSection.CodexProvider -> listOf(R.string.cxprovider_idle, R.string.cxmodel_context_window)
            SettingsSection.CodexAccount -> listOf(R.string.codex_builtin_title, R.string.codex_login_quota_title)
            SettingsSection.Permissions -> listOf(R.string.settings_agent_engine_auto_approve, R.string.root_access_title)
            SettingsSection.AppPermissions -> listOf(R.string.settings_shizuku, R.string.settings_permission_storage,
                R.string.settings_permission_apk_install, R.string.settings_permission_overlay, R.string.settings_permission_battery)
            SettingsSection.Skills -> listOf(R.string.cx_native_skills, R.string.cx_native_plugins, R.string.cx_skill_files)
            SettingsSection.Plugins -> listOf(R.string.plugins_settings_title, R.string.plugins_import)
            else -> emptyList()
        }
        val terms = keywords.map { stringResource(it) }.joinToString() + when (section) {
            SettingsSection.Skills -> " Hooks"
            SettingsSection.AgentEngine -> " /goal"
            else -> ""
        }
        add(stringResource(section.titleRes), terms) { open(section) }
    }
    add(stringResource(R.string.terminal_settings_title), action = terminal)
    add(stringResource(R.string.settings_background_image), action = background)
    add(stringResource(R.string.settings_language), action = languageSheet)
    add(stringResource(R.string.settings_user_guide), action = manual)
    val slots = setOf(PluginUiSlots.SETTINGS_GENERAL, PluginUiSlots.SETTINGS_AI,
        PluginUiSlots.SETTINGS_ENVIRONMENT, PluginUiSlots.SETTINGS_PERMISSIONS,
        PluginUiSlots.SETTINGS_DATA, PluginUiSlots.SETTINGS_HELP)
    pages.filter { it.slot in slots }.forEach { page ->
        add(page.title.resolve(language)) { openPage(page) }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.lg)) {
        if (rows.isEmpty()) Text(stringResource(R.string.chat_search_no_result))
        else SettingsGroup {
            rows.forEachIndexed { index, (title, action) ->
                if (index > 0) SettingsDivider()
                SettingsRow(title = title, onClick = action)
            }
        }
    }
}
