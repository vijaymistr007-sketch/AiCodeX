package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aicode.R
import androidx.hilt.navigation.compose.hiltViewModel
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppSwitch
import compose.icons.FeatherIcons
import compose.icons.feathericons.Download
import compose.icons.feathericons.Clock
import compose.icons.feathericons.Zap
import com.aicode.feature.agent.domain.codex.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private enum class ConfigPage(@param:androidx.annotation.StringRes val title: Int) {
    Features(R.string.cx_config_features), Import(R.string.cx_config_import), History(R.string.cx_config_history)
}

@Composable
internal fun CodexConfigActions(model: NativeExtensionsViewModel = hiltViewModel()) {
    var page by remember { mutableStateOf<ConfigPage?>(null) }
    ConfigPage.entries.forEach { target ->
        val icon = when (target) {
            ConfigPage.Features -> FeatherIcons.Zap
            ConfigPage.Import -> FeatherIcons.Download
            ConfigPage.History -> FeatherIcons.Clock
        }
        SettingsDivider(insetForIcon = true)
        SettingsRow(icon, stringResource(target.title), onClick = { page = target })
    }
    page?.let { target -> key(target) {
        ConfigDialog(target, model.backend, onClose = { page = null })
    } }
}

@Composable
private fun ConfigDialog(page: ConfigPage, backend: CodexBackend, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val readFailure = stringResource(R.string.codex_read_retry)
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var features by remember { mutableStateOf(emptyList<RuntimeFeature>()) }
    var entries by remember { mutableStateOf(emptyList<JsonObject>()) }
    var selected by remember { mutableStateOf(emptySet<Int>()) }
    var confirm by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<RuntimeFeature?>(null) }
    fun runAction(failure: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = ""
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice = failure }
            finally { busy = false }
        }
    }
    fun refresh() = runAction(readFailure) {
        when (page) {
            ConfigPage.Features -> features = runtimeFeatures { backend.extensionRequest("experimentalFeature/list", it) }
            ConfigPage.Import -> {
                entries = backend.extensionRequest("externalAgentConfig/detect", buildJsonObject {
                    put("includeHome", true)
                }).getValue("items").jsonArray.map { it.jsonObject }
                selected = emptySet()
            }
            ConfigPage.History -> entries = backend.extensionRequest("externalAgentConfig/import/readHistories")
                .getValue("data").jsonArray.map { it.jsonObject }
        }
        if (entries.isEmpty() && features.isEmpty()) notice = when (page) {
            ConfigPage.Import -> "主目录中未检测到可导入的配置。"
            ConfigPage.History -> "暂无已完成的导入记录。"
            ConfigPage.Features -> "当前 CLI 没有可切换的实验功能。"
        }
    }
    LaunchedEffect(Unit) { refresh() }
    AlertDialog(onDismissRequest = { if (!busy) onClose() }, title = { Text(stringResource(page.title)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            if (page == ConfigPage.Features) Text("影响当前 CLI 进程中的所有会话，重启后按配置加载。")
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (notice.isNotEmpty()) Text(notice)
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                items(features, key = { it.name }) { feature ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(feature.title)
                            if (feature.description.isNotBlank()) Text(feature.description, style = MaterialTheme.typography.bodySmall)
                        }
                        AppSwitch(checked = feature.enabled, enabled = !busy, onCheckedChange = { pending = feature })
                    }
                }
                itemsIndexed(entries) { index, item ->
                    if (page == ConfigPage.Import) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(index in selected, enabled = !busy, onCheckedChange = {
                            selected = if (it) selected + index else selected - index
                        })
                        Column {
                            Text(item["itemType"]?.jsonPrimitive?.content.orEmpty())
                            Text(item["description"]?.jsonPrimitive?.content.orEmpty(), style = MaterialTheme.typography.bodySmall)
                            item["cwd"]?.jsonPrimitive?.contentOrNull?.let { Text(it) }
                        }
                    } else {
                        Text(item["importId"]?.jsonPrimitive?.content.orEmpty())
                        Text("成功 ${item["successes"]?.jsonArray?.size} 项 · 失败 ${item["failures"]?.jsonArray?.size} 项")
                    }
                }
            }
        }
    }, dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("关闭") } }, confirmButton = {
        Row {
            TextButton(enabled = !busy, onClick = { refresh() }) { Text("刷新") }
            if (page == ConfigPage.Import) TextButton(enabled = !busy && selected.isNotEmpty(), onClick = { confirm = true }) {
                Text("导入 ${selected.size} 项")
            }
        }
    })
    val feature = pending
    if (confirm || feature != null) AlertDialog(onDismissRequest = { confirm = false; pending = null },
        title = { Text(if (feature == null) "确认导入 ${selected.size} 项？" else "${if (feature.enabled) "关闭" else "开启"} ${feature.title}？") },
        text = { Text(if (feature == null) "导入可能更改已有配置，并引入可执行的服务或脚本。请只导入可信来源。" else "此更改会影响当前 CLI 进程的所有会话。") },
        dismissButton = { TextButton(onClick = { confirm = false; pending = null }) { Text("取消") } },
        confirmButton = { TextButton(onClick = {
            confirm = false
            pending = null
            if (feature == null) runAction("未确认导入结果，请先检查导入记录。") {
                val response = backend.extensionRequest("externalAgentConfig/import", migrationParams(selected.sorted().map { entries[it] }))
                selected = emptySet()
                notice = "已提交 ${response.getValue("importId").jsonPrimitive.content}，请在导入记录中查看结果。"
            } else runAction("未确认更改，请刷新查看实际状态。") {
                val result = backend.extensionRequest("experimentalFeature/enablement/set", buildJsonObject {
                    putJsonObject("enablement") { put(feature.name, !feature.enabled) }
                })
                val enabled = result.getValue("enablement").jsonObject.getValue(feature.name).jsonPrimitive.boolean
                features = features.map { if (it.name == feature.name) it.copy(enabled = enabled) else it }
            }
        }) { Text("确认") } })
}
