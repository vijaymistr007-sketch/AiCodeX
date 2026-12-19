package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AdaptiveModalBottomSheet
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.AppTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.aicode.feature.agent.domain.codex.CodexModelProfile
import com.aicode.feature.settings.presentation.codexDraft
import com.aicode.feature.settings.presentation.codexModelId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CodexModelEditor(
    model: String,
    saved: Map<String, CodexModelProfile>,
    entries: Map<String, CodexModelProfile?>,
    existingModelIds: Set<String>,
    onDismiss: () -> Unit,
    onApply: (String, CodexModelProfile) -> Unit
) {
    var locked by remember(model, saved) { mutableStateOf(model in saved) }
    var profile by remember(model) { mutableStateOf(codexDraft(model, saved[model], entries)) }
    fun toFields(model: String, profile: CodexModelProfile) =
        mutableStateListOf(model, profile.contextWindow?.toString().orEmpty(),
            profile.inputWindow?.toString().orEmpty(), profile.outputWindow?.toString().orEmpty(),
            profile.inputPrice?.toString().orEmpty(), profile.outputPrice?.toString().orEmpty(),
            profile.cacheRead?.toString().orEmpty(), profile.cacheWrite?.toString().orEmpty())
    var fields by remember(model) { mutableStateOf(toFields(model, profile)) }
    var resetting by remember(model) { mutableStateOf(false) }
    var confirming by remember(model) { mutableStateOf(false) }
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
    val labels = listOf(R.string.codex_provider_model_id, R.string.cxmodel_context_window,
        R.string.cxmodel_input_window, R.string.cxmodel_output_window, R.string.cxmodel_input_price,
        R.string.cxmodel_output_price, R.string.cxmodel_cache_read, R.string.cxmodel_cache_write)
    val context = fields[1].toIntOrNull()
    val duplicateId = fields[0].trim() != model.trim() && fields[0].trim() in existingModelIds
    val invalid = fields.mapIndexed { i, value ->
        when {
            i == 0 -> !codexModelId.matches(value.trim())
            value.isBlank() -> false
            i <= 3 -> value.toIntOrNull()?.let { it <= 0 || (context != null && it > context) } ?: true
            else -> value.toDoubleOrNull()?.let { !it.isFinite() || it < 0 } ?: true
        }
    }
    AdaptiveModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(stringResource(R.string.cxmodel_editor_title), style = MaterialTheme.typography.titleLarge)
            labels.forEachIndexed { i, label ->
                if (i == 4) Text(stringResource(R.string.cxmodel_price_unit), style = MaterialTheme.typography.titleSmall)
                if (i == 1) {
                    Text(stringResource(when {
                        locked -> R.string.cxmodel_saved_profile
                        entries[fields[0].trim()] != null -> R.string.cxmodel_detected_profile
                        fields[0].trim() in entries -> R.string.cxmodel_id_only
                        else -> R.string.cxmodel_unknown_profile
                    }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { resetting = true }, enabled = !invalid[0]) {
                        Text(stringResource(R.string.cxmodel_reset))
                    }
                }
                AppTextField(fields[i], {
                    if (i == 0 && !locked) fill(it) else {
                        if (i != 0) locked = true
                        fields[i] = it
                    }
                }, label = stringResource(label), singleLine = true, isError = invalid[i],
                    keyboardOptions = KeyboardOptions(keyboardType = when (i) {
                        0 -> KeyboardType.Text
                        in 1..3 -> KeyboardType.Number
                        else -> KeyboardType.Decimal
                    }))
            }
            Text(stringResource(R.string.cxmodel_capabilities), style = MaterialTheme.typography.titleMedium)
            CapabilityRow(stringResource(R.string.cxmodel_image_input), profile.imageInput) { edit(profile.copy(imageInput = it)) }
            CapabilityRow(stringResource(R.string.cxmodel_image_output), profile.imageOutput) { edit(profile.copy(imageOutput = it)) }
            CapabilityRow(stringResource(R.string.cxmodel_tool_calling), profile.tools) { edit(profile.copy(tools = it)) }
            CapabilityRow(stringResource(R.string.cxmodel_reasoning_capability), profile.reasoning) { edit(profile.copy(reasoning = it)) }
            if (profile.reasoning) {
                Text(stringResource(R.string.cxmodel_reasoning_effort), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.cxmodel_effort_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                CapabilityRow(stringResource(R.string.cxmodel_disable_reasoning), profile.canDisable) { edit(profile.copy(canDisable = it)) }
                val effortLabels = listOf(
                    "minimal" to R.string.chat_reasoning_effort_minimal,
                    "low" to R.string.chat_reasoning_effort_low,
                    "medium" to R.string.chat_reasoning_effort_medium,
                    "high" to R.string.chat_reasoning_effort_high,
                    "xhigh" to R.string.chat_reasoning_effort_xhigh,
                    "max" to R.string.chat_reasoning_effort_max
                )
                effortLabels.forEach { (key, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${stringResource(label)} ($key)", Modifier.weight(1f))
                        Checkbox(key in profile.efforts, { checked ->
                            edit(profile.copy(efforts = if (checked) profile.efforts + key else profile.efforts - key))
                        })
                    }
                }
            }
            Text(stringResource(R.string.cxmodel_profile_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (duplicateId) Text(stringResource(R.string.cxmodel_duplicate), color = MaterialTheme.colorScheme.error)
            if (invalid.any { it }) Text(stringResource(R.string.cxmodel_validation), color = MaterialTheme.colorScheme.error)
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
                    title = { Text(stringResource(if (resetting) R.string.cxmodel_reset_title else R.string.cxmodel_apply_title)) },
                    text = { Text(if (confirming) stringResource(R.string.cxmodel_overwrite_profile, fields[0].trim())
                        else stringResource(if (fields[0] !in entries) R.string.cxmodel_reset_unknown_body else R.string.cxmodel_reset_body)) },
                    confirmButton = { TextButton(onClick = {
                        if (resetting) fill(fields[0], reset = true) else applyDraft()
                        cancel()
                    }) { Text(stringResource(if (resetting) R.string.cxmodel_reset_action else R.string.cxmodel_apply_action)) } },
                    dismissButton = { TextButton(onClick = { cancel() }) { Text(stringResource(R.string.cxmodel_cancel)) } })
            }
            Button(onClick = {
                if (fields[0].trim() != model.trim()) confirming = true else applyDraft()
            }, enabled = invalid.none { it } && !duplicateId, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cxmodel_apply_to_provider))
            }
        }
    }
}

@Composable
private fun CapabilityRow(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        AppSwitch(checked, change)
    }
}
