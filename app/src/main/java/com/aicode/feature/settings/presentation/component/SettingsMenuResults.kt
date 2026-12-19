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
    manual: () -> Unit,
    onboarding: () -> Unit
) {
    val rows = mutableListOf<Pair<String, () -> Unit>>()
    fun add(title: String, keywords: String = "", action: () -> Unit) {
        if (title.contains(query, true) || keywords.contains(query, true)) rows.add(title to action)
    }
    val engineTerms = listOf(stringResource(R.string.cx_models), stringResource(R.string.cx_connection),
        stringResource(R.string.cx_behavior)).joinToString()
    for (section in SettingsSection.entries) {
        when (section) {
            SettingsSection.Menu, SettingsSection.PluginDetail, SettingsSection.PluginStoreDetail,
            SettingsSection.PluginDevDetail, SettingsSection.PluginPage, SettingsSection.SessionDetail,
            SettingsSection.Document -> continue
            else -> add(stringResource(section.titleRes), if (section == SettingsSection.AgentEngine) engineTerms else "") { open(section) }
        }
    }
    add(stringResource(R.string.terminal_settings_title), action = terminal)
    add(stringResource(R.string.settings_background_image), action = background)
    add(stringResource(R.string.settings_language), action = languageSheet)
    add(stringResource(R.string.settings_user_guide), action = manual)
    add(stringResource(R.string.settings_rerun_onboarding), action = onboarding)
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
