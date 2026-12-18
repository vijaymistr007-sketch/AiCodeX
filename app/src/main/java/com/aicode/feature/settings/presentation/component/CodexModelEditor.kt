package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aicode.feature.agent.domain.codex.CodexModelProfile
import com.aicode.feature.settings.presentation.codexDraft
import com.aicode.feature.settings.presentation.codexModelId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CodexModelEditor(
    model: String,
    saved: Map<String, CodexModelProfile>,
    entries: Map<String, CodexModelProfile?>,
    onDismiss: () -> Unit,
    onApply: (String, CodexModelProfile) -> Unit
) {
    var locked by remember { mutableStateOf(model in saved) }
    var profile by remember { mutableStateOf(codexDraft(model, saved[model], entries)) }
    fun toFields(model: String, profile: CodexModelProfile) =
        mutableStateListOf(model, profile.contextWindow?.toString().orEmpty(),
            profile.inputWindow?.toString().orEmpty(), profile.outputWindow?.toString().orEmpty(),
            profile.inputPrice?.toString().orEmpty(), profile.outputPrice?.toString().orEmpty(),
            profile.cacheRead?.toString().orEmpty(), profile.cacheWrite?.toString().orEmpty())
    var fields by remember { mutableStateOf(toFields(model, profile)) }
    var resetting by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    fun fill(id: String, reset: Boolean = false) {
        val existing = if (reset) null else saved[id.trim()]
        profile = codexDraft(id, existing, entries)
        fields = toFields(id, profile)
        locked = existing != null
    }
    LaunchedEffect(entries) {
        if (!locked) fill(fields[0])
    }
    fun edit(value: CodexModelProfile) {
        locked = true
        profile = value
    }
    val labels = listOf("模型名称 / ID", "总上下文窗口 (Token)", "输入窗口 (Token)", "输出窗口 (Token)",
        "输入价格", "输出价格", "缓存读取价格", "缓存写入价格")
    val context = fields[1].toIntOrNull()
    val invalid = fields.mapIndexed { i, value ->
        when {
            i == 0 -> !codexModelId.matches(value.trim())
            value.isBlank() -> false
            i <= 3 -> value.toIntOrNull()?.let { it <= 0 || (context != null && it > context) } ?: true
            else -> value.toDoubleOrNull()?.let { !it.isFinite() || it < 0 } ?: true
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("编辑模型", style = MaterialTheme.typography.titleLarge)
            labels.forEachIndexed { i, label ->
                if (i == 4) Text("价格 (USD / 1M tokens)")
                if (i == 1) {
                    Text(when {
                        locked -> "已保留当前配置，修改 ID 不会自动覆盖。"
                        entries[fields[0].trim()] != null -> "已按供应商返回的规格预填，未返回的项目留空或不勾选。"
                        fields[0].trim() in entries -> "供应商仅返回模型 ID，未提供可用规格，请手动填写。"
                        else -> "未获取到该 ID 的规格，请获取模型列表或手动填写。"
                    }, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { resetting = true }, enabled = !invalid[0]) { Text("重置为模型默认值") }
                }
                OutlinedTextField(fields[i], {
                    if (i == 0 && !locked) fill(it) else {
                        if (i != 0) locked = true
                        fields[i] = it
                    }
                }, Modifier.fillMaxWidth(),
                    label = { Text(label) }, singleLine = true, isError = invalid[i],
                    keyboardOptions = KeyboardOptions(keyboardType = when (i) {
                        0 -> KeyboardType.Text
                        in 1..3 -> KeyboardType.Number
                        else -> KeyboardType.Decimal
                    }))
            }
            Text("能力", style = MaterialTheme.typography.titleMedium)
            CapabilityRow("图片输入", profile.imageInput) { edit(profile.copy(imageInput = it)) }
            CapabilityRow("图片输出", profile.imageOutput) { edit(profile.copy(imageOutput = it)) }
            CapabilityRow("工具调用", profile.tools) { edit(profile.copy(tools = it)) }
            CapabilityRow("推理能力", profile.reasoning) { edit(profile.copy(reasoning = it)) }
            if (profile.reasoning) {
                Text("思考档位", style = MaterialTheme.typography.titleMedium)
                Text("不勾选时使用默认档位。实际可用档位取决于 CLI 和模型。", style = MaterialTheme.typography.bodySmall)
                CapabilityRow("可以关闭思考", profile.canDisable) { edit(profile.copy(canDisable = it)) }
                listOf("minimal", "low", "medium", "high", "xhigh", "max").forEachIndexed { i, key ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(listOf("极低", "低", "中", "高", "极高", "最高")[i] + " ($key)", Modifier.weight(1f))
                        Checkbox(key in profile.efforts, { checked ->
                            edit(profile.copy(efforts = if (checked) profile.efforts + key else profile.efforts - key))
                        })
                    }
                }
            }
            Text("窗口与价格可留空。能力标记不会改变服务端支持范围。应用后请保存供应商。", style = MaterialTheme.typography.bodySmall)
            if (invalid.any { it }) Text("请检查模型 ID、窗口正整数和非负价格。单项窗口不能超过总窗口。", color = MaterialTheme.colorScheme.error)
            fun applyDraft() {
                onApply(fields[0].trim(), profile.copy(contextWindow = context,
                    inputWindow = fields[2].toIntOrNull(), outputWindow = fields[3].toIntOrNull(),
                    inputPrice = fields[4].toDoubleOrNull(), outputPrice = fields[5].toDoubleOrNull(),
                    cacheRead = fields[6].toDoubleOrNull(), cacheWrite = fields[7].toDoubleOrNull()))
            }
            if (resetting || confirming) {
                fun cancel() {
                    resetting = false
                    confirming = false
                }
                AlertDialog(onDismissRequest = { cancel() },
                    title = { Text(if (resetting) "重置为模型默认值？" else "应用到其他模型？") },
                    text = { Text(when {
                        confirming -> "将替换 ${fields[0].trim()} 可能已有的配置。"
                        entries[fields[0].trim()] == null -> "没有匹配的规格。将清空窗口和价格，关闭所有能力。"
                        else -> "将按供应商返回的规格替换当前窗口、价格、能力和思考档位。"
                    }) },
                    confirmButton = { TextButton(onClick = {
                        if (resetting) fill(fields[0], reset = true) else applyDraft()
                        cancel()
                    }) { Text(if (resetting) "重置" else "应用") } },
                    dismissButton = { TextButton(onClick = { cancel() }) { Text("取消") } })
            }
            Button(onClick = {
                if (fields[0].trim() != model.trim()) confirming = true else applyDraft()
            }, enabled = invalid.none { it }, modifier = Modifier.fillMaxWidth()) { Text("应用到供应商") }
        }
    }
}

@Composable
private fun CapabilityRow(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked, change)
    }
}
