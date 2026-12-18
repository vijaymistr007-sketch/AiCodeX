package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.presentation.CodexPromptViewModel

/**
 * 「Codex 提示词」设置页：编辑容器里的 `~/.codex/AGENTS.md`（Codex 全局指令）。
 */
@Composable
fun CodexPromptSection(
    viewModel: CodexPromptViewModel = hiltViewModel()
) {
    val text by viewModel.text.collectAsStateWithLifecycle()
    val busy by viewModel.loading.collectAsStateWithLifecycle()
    val ready by viewModel.ready.collectAsStateWithLifecycle()
    val failed by viewModel.failed.collectAsStateWithLifecycle()
    val loading = busy || !ready
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl)
    ) {
        SettingsGroupHeader(stringResource(R.string.cx_builtin_prompt))
        if (failed) Text(stringResource(R.string.common_error), color = MaterialTheme.colorScheme.error)
        if (!ready && !busy) OutlinedButton(onClick = viewModel::load) { Text(stringResource(R.string.common_retry)) }
        SettingsGroupHeader(stringResource(R.string.cx_templates))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            for ((title, body) in listOf(
                R.string.cx_implement to R.string.cx_implement_text,
                R.string.cx_review to R.string.cx_review_text,
                R.string.cx_debug to R.string.cx_debug_text
            )) {
                val template = stringResource(body)
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(Spacing.xs),
                    enabled = !loading && !saving && !text.contains(template),
                    onClick = { viewModel.update(if (text.isBlank()) template else "$text\n\n$template") }
                ) { Text(stringResource(title)) }
            }
        }
        SettingsGroupHeader("~/.codex/AGENTS.md")
        SettingsGroup {
            Column(modifier = Modifier.padding(Spacing.md)) {
                AppTextField(
                    value = text,
                    onValueChange = { viewModel.update(it) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = stringResource(R.string.settings_codex_prompt_hint),
                    singleLine = false,
                    minLines = 8,
                    maxLines = 20,
                    enabled = !loading && !saving
                )
            }
        }
        Text(
            text = stringResource(R.string.settings_codex_prompt_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText,
            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
        )
        SettingsGroup {
            SettingsRow(
                title = if (saving) stringResource(R.string.common_saving) else stringResource(R.string.common_save),
                onClick = { if (!saving) viewModel.save() },
                enabled = !loading && !saving,
                trailing = {
                    if (saved) {
                        Text(
                            text = stringResource(R.string.common_saved),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )
        }
    }
}
