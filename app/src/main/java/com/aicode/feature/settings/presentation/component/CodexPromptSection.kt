package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Column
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
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Spacing.xl)
    ) {
        SettingsGroupHeader(text = stringResource(R.string.settings_codex_prompt))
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
