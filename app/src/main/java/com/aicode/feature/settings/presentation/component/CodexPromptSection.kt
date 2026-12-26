package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.presentation.CodexPromptViewModel
import com.aicode.feature.agent.domain.codex.CODEX_DEVELOPER_INSTRUCTIONS

@Composable
fun CodexPromptSection(
    viewModel: CodexPromptViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val subtle = MaterialTheme.semanticColors.subtleText
    val error = state.error
    val context = LocalContext.current
    val basePrompt by viewModel.basePrompt.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    var feedback by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    val original by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) {
            try {
                context.assets.open("codex-prompts/0.179.0.md").bufferedReader().use { it.readText() }
            } catch (_: java.io.IOException) { "" }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = Spacing.xs) {
            listOf("CLI 原文", "全局指令", "应用附加说明").forEachIndexed { index, title ->
                Tab(selected = selectedTab == index, onClick = { selectedTab = index }, text = { Text(title) })
            }
        }
        if (selectedTab == 0) SettingsGroup {
            Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) prompt@{
                Text("Codex CLI 0.179.0 · 内置基础提示词", style = type.titleSmall, color = colors.primary)
                Text(if (basePrompt == null) "当前未覆盖，由 CLI 按模型选择指令。" else "已启用自定义基础提示词。原文不受影响。",
                    style = type.labelMedium, color = subtle)
                Text("来源：codex-rs/models-manager/prompt.md。此处展示随安装包提供的原文，不包含模型专属指令、项目规则或应用附加说明。在线升级 CLI 后版本可能不同。", style = type.bodySmall, color = subtle)
                val source = original
                if (source.isNullOrEmpty()) {
                    Text(if (source == null) "正在读取原文…" else "未找到内置提示词资源，请检查安装包。")
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { editing = !editing }) {
                            Text(if (editing) "返回只读原文" else "编辑自定义提示词")
                        }
                        TextButton(onClick = {
                            context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                                android.content.ClipData.newPlainText("Codex CLI 0.179.0", source))
                        }) { Text("复制原文") }
                    }
                    if (!editing) {
                        SelectionContainer { Text(source, style = type.bodyMedium) }
                        return@prompt
                    }
                    Text("自定义基础提示词 · 保存或恢复默认仅对新会话生效。", style = type.bodySmall, color = subtle)
                    val saved = basePrompt ?: source
                    val text = draft ?: saved
                    val changed = text != saved
                    fun persist(value: String?) {
                        feedback = if (viewModel.saveBasePrompt(value)) {
                            draft = null
                            if (value == null) "已恢复默认" else "已保存"
                        } else {
                            if (value == null) "恢复默认失败，请重试" else "保存失败，请重试"
                        }
                    }
                    AppTextField(
                        value = text,
                        onValueChange = {
                            draft = it.takeUnless { value -> value == saved }
                            feedback = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        minLines = 8,
                        maxLines = 20
                    )
                    Text(feedback ?: if (changed) "有未保存的修改" else "暂无修改",
                        style = type.bodySmall, color = if (changed) colors.primary else subtle)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        OutlinedButton(onClick = { confirmReset = true }, enabled = basePrompt != null || changed,
                            modifier = Modifier.weight(1f)) { Text("恢复默认") }
                        Button(onClick = { persist(text) }, enabled = changed,
                            modifier = Modifier.weight(1f)) { Text("保存提示词") }
                    }
                    if (confirmReset) {
                        AlertDialog(
                            onDismissRequest = { confirmReset = false },
                            title = { Text("恢复默认提示词？") },
                            text = { Text("将删除自定义提示词并丢弃未保存的修改。AGENTS.md 不受影响。") },
                            confirmButton = {
                                TextButton(onClick = {
                                    confirmReset = false
                                    persist(null)
                                }) { Text("恢复默认") }
                            },
                            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("取消") } }
                        )
                    }
                    TextButton(onClick = {
                        context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                            android.content.ClipData.newPlainText("AiCodeX", text))
                    }) { Text("复制自定义全文") }
                }
            }
        }
        if (selectedTab == 1) {
        Text("Agent 提示词", style = type.titleMedium)
        if (state.original == null) {
            SettingsGroup {
                Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text("~/.codex/AGENTS.md", style = type.labelMedium, color = subtle)
                    if (error == null) {
                        Text("正在读取全局指令…", style = type.bodyMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        Text(error, style = type.bodyMedium, color = colors.error)
                        OutlinedButton(onClick = viewModel::retryLoad) { Text("重新读取") }
                    }
                }
            }
            return@Column
        }
        SettingsGroup {
            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(stringResource(R.string.cx_templates), style = type.titleSmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    for ((title, body) in listOf(
                        R.string.cx_implement to R.string.cx_implement_text,
                        R.string.cx_review to R.string.cx_review_text,
                        R.string.cx_debug to R.string.cx_debug_text
                    )) {
                        val template = stringResource(body)
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(Spacing.xs),
                            enabled = state.editable && template !in state.text,
                            onClick = { viewModel.appendTemplate(template) }
                        ) { Text(stringResource(title)) }
                    }
                }
            }
        }
        SettingsGroup {
            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("全局指令", style = type.titleMedium)
                    Text("${state.text.codePointCount(0, state.text.length)} 字", style = type.labelMedium, color = subtle)
                }
                Text("~/.codex/AGENTS.md", style = type.bodySmall, color = subtle)
                AppTextField(
                    value = state.text,
                    onValueChange = viewModel::update,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "例如：用中文回复，修改代码后说明验证结果。",
                    singleLine = false,
                    minLines = 8,
                    maxLines = 20,
                    enabled = state.editable
                )
                Text(
                    text = when {
                        error != null -> error
                        state.saving -> stringResource(R.string.common_saving)
                        state.saved -> stringResource(R.string.common_saved)
                        state.canSave && state.text.isBlank() -> "保存后将清空全局指令"
                        state.canSave -> "有未保存的修改"
                        else -> "暂无修改"
                    },
                    style = type.bodySmall,
                    color = when {
                        error != null -> colors.error
                        state.saved || state.canSave -> colors.primary
                        else -> subtle
                    }
                )
                Button(onClick = viewModel::save, enabled = state.canSave, modifier = Modifier.fillMaxWidth()) {
                    Text(if (error != null) "重试保存" else "保存全局指令")
                }
            }
        }
        }
        if (selectedTab == 2) {
            SettingsGroup {
                Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text("AiCodeX 附加说明", style = type.titleSmall, color = colors.primary)
                    Text("这段做事说明由 AiCodeX 作为 developerInstructions 附加，不属于 CLI 内置原文。", style = type.bodySmall, color = subtle)
                    SelectionContainer { Text(CODEX_DEVELOPER_INSTRUCTIONS, style = type.bodyMedium) }
                    TextButton(onClick = {
                        context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                            android.content.ClipData.newPlainText("Codex 做事说明", CODEX_DEVELOPER_INSTRUCTIONS))
                    }) { Text("复制做事说明") }
                }
            }
        }
    }
}
