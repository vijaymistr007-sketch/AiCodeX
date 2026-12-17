package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.aicode.feature.agent.presentation.component.AgentActionButton
import com.aicode.feature.settings.presentation.CodexSessionsViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.MessageSquare

/**
 * 「Codex 会话」设置页：列出 Codex 线程，支持恢复 / 分叉 / 归档 / 删除。
 */
@Composable
fun CodexSessionsSection(
    viewModel: CodexSessionsViewModel = hiltViewModel()
) {
    val threads by viewModel.threads.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Spacing.xl)
    ) {
        SettingsGroupHeader(text = stringResource(R.string.settings_codex_sessions))
        if (loading) {
            Text(
                text = stringResource(R.string.common_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            )
        } else if (threads.isEmpty()) {
            Text(
                text = stringResource(R.string.settings_codex_sessions_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            )
        } else {
            SettingsGroup {
                threads.forEachIndexed { index, thread ->
                    if (index > 0) SettingsDivider()
                    SettingsRow(
                        icon = FeatherIcons.MessageSquare,
                        title = thread.title.ifBlank { thread.id },
                        subtitle = thread.id,
                        trailing = {
                            Row {
                                AgentActionButton(
                                    text = stringResource(R.string.codex_resume),
                                    onClick = { viewModel.resume(thread.id) }
                                )
                                AgentActionButton(
                                    text = stringResource(R.string.codex_fork),
                                    onClick = { viewModel.fork(thread.id) }
                                )
                                AgentActionButton(
                                    text = stringResource(R.string.codex_archive),
                                    onClick = { viewModel.archive(thread.id) }
                                )
                                AgentActionButton(
                                    text = stringResource(R.string.common_delete),
                                    onClick = { viewModel.delete(thread.id) }
                                )
                            }
                        }
                    )
                }
            }
        }
        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            )
        }
        SettingsGroup {
            SettingsRow(
                title = stringResource(R.string.common_refresh),
                onClick = { viewModel.refresh() }
            )
        }
    }
}
