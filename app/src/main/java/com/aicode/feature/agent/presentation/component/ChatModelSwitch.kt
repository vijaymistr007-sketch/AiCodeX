package com.aicode.feature.agent.presentation.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.feature.agent.domain.codex.cliEfforts
import com.aicode.core.theme.Spacing
import com.aicode.feature.settings.presentation.AgentEngineViewModel
import com.aicode.feature.agent.presentation.run.SessionModel
import com.aicode.feature.agent.presentation.run.SessionModelStore
import kotlin.math.roundToInt
import compose.icons.FeatherIcons
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.Zap

@Composable
internal fun ChatModelSwitch(
    sessionId: String,
    enabled: Boolean,
    onOpenSettings: () -> Unit = {},
    showModelName: Boolean = false,
    engine: AgentEngineViewModel = hiltViewModel(),
) {
    val providers by engine.providerList.collectAsStateWithLifecycle()
    val globalId by engine.activeProviderId.collectAsStateWithLifecycle()
    val globalModel by engine.model.collectAsStateWithLifecycle()
    val globalEffort by engine.effort.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val store = remember(context) { SessionModelStore(context) }
    var saved by remember(sessionId, store) { mutableStateOf(store.read(sessionId)) }
    val id = if (saved == null) globalId else saved?.providerId
    val model = saved?.model ?: globalModel
    val fast = saved?.fast == true
    val active = providers.firstOrNull { it.id == id }
    val modelId = model.ifBlank { active?.model.orEmpty() }
    val options = active?.profiles?.get(modelId).cliEfforts()
    val effort = (saved?.effort ?: globalEffort).takeIf { it in options }.orEmpty()
    val base = stringArrayResource(R.array.cx_efforts)
    val off = stringResource(R.string.common_close)
    val minimal = stringResource(R.string.chat_reasoning_effort_minimal)
    val labels = options.map {
        when (it) {
            "none" -> off
            "minimal" -> minimal
            "low" -> base[1]
            "medium" -> base[2]
            "high" -> base[3]
            "xhigh" -> base[4]
            "max" -> stringResource(R.string.chat_reasoning_effort_max)
            else -> base.first()
        }
    }
    val display = modelId.ifBlank { stringResource(R.string.cx_session_official) }
    val modelAccessibility = stringResource(R.string.chat_model_picker_accessibility, display)
    val title = stringResource(R.string.settings_codex_effort)
    val strength = labels.getOrNull(options.indexOf(effort)) ?: effort
    var open by remember(sessionId, enabled) { mutableStateOf(false) }
    var thinking by remember(sessionId, enabled) { mutableStateOf(false) }
    fun applySelection(next: SessionModel?) {
        store.save(sessionId, next)
        saved = next
        open = false
        thinking = false
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { open = true },
            enabled = enabled,
            modifier = Modifier
                .size(36.dp)
                .semantics { contentDescription = modelAccessibility }
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .06f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    FeatherIcons.Cpu,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        if (showModelName) {
            Text(
                display,
                Modifier.weight(1f).padding(start = Spacing.sm)
                    .clickable(enabled = enabled) { open = true }
                    .semantics { contentDescription = modelAccessibility },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (strength.isNotBlank()) Text(
                if (fast) "Fast · $strength" else "✦ $strength",
                Modifier.semantics { contentDescription = "$title $strength" }
                    .clickable(enabled = enabled) { thinking = true }
                    .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            DropdownMenu(expanded = thinking && enabled, onDismissRequest = { thinking = false },
                modifier = Modifier.width(260.dp)) {
                var level by remember(sessionId, id, modelId, options, effort) { mutableIntStateOf(options.indexOf(effort).coerceAtLeast(0)) }
                Column(Modifier.padding(horizontal = Spacing.lg), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconToggleButton(checked = fast, onCheckedChange = { value ->
                            val next = SessionModel(id, model, effort, value)
                            store.save(sessionId, next)
                            saved = next
                        }) {
                            Icon(FeatherIcons.Zap, "Fast", tint = if (fast) Color(0xFF9870ED) else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        Text(labels[level], color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = { applySelection(SessionModel(id, model, "", fast)) }) {
                            Text(labels.first())
                        }
                    }
                    if (options.size == 1) return@Column
                    Box(contentAlignment = Alignment.Center) {
                        val flow = rememberInfiniteTransition(label = "effort").animateFloat(
                            initialValue = -0.25f, targetValue = 1.25f,
                            animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
                            label = "highlight"
                        )
                        Box(Modifier.fillMaxWidth().padding(horizontal = Spacing.md).height(12.dp)
                            .clip(CircleShape)
                            .background(Brush.horizontalGradient(listOf(Color(0xFF6389F7), Color(0xFFB366EC))))
                            .drawBehind {
                                val x = size.width * flow.value
                                val radius = size.width * 0.25f
                                drawRect(Brush.horizontalGradient(
                                    listOf(Color.Transparent, Color.White.copy(alpha = 0.46f), Color.Transparent),
                                    startX = x - radius, endX = x + radius
                                ))
                            })
                        Slider(value = level.toFloat(), onValueChange = { level = it.roundToInt().coerceIn(options.indices) },
                            valueRange = 0f..options.lastIndex.toFloat(), steps = options.size - 2,
                            colors = SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
                                thumbColor = MaterialTheme.colorScheme.onSurface),
                            onValueChangeFinished = { applySelection(SessionModel(id, model, options[level], fast)) })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        labels.forEachIndexed { i, label ->
                            Text(label, Modifier.clickable { applySelection(SessionModel(id, model, options[i], fast)) }
                                .padding(vertical = Spacing.sm), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
    if (open && enabled) ChatModelPicker(id, model,
        onOpenSettings = onOpenSettings,
        onSelect = { provider, selected ->
            val nextEffort = if (provider == id && selected == modelId) effort else ""
            applySelection(SessionModel(provider, selected, nextEffort, fast))
        },
        onReset = { applySelection(null) }, onDismiss = { open = false })
}
