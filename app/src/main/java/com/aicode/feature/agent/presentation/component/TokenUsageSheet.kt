package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import compose.icons.FeatherIcons
import compose.icons.feathericons.BarChart2
import compose.icons.feathericons.Layers
import compose.icons.feathericons.PieChart
import compose.icons.feathericons.X

/** 会话 Token 用量面板的数据快照。 */
internal data class TokenUsageSummary(
    val totalInputTokens: Long = 0,
    val totalOutputTokens: Long = 0,
    val cachedInputTokens: Long = 0,
    val contextInputTokens: Int = 0,
    val contextBudget: Int = 0,
    val turnCount: Int = 0,
    val stepCount: Int = 0,
    val callCount: Int = 0,
    val modelDurationMs: Long = 0,
    val avgTtftMs: Int? = null,
    val avgTps: Int? = null
)

private val CodexMono = FontFamily(Font(R.font.jetbrains_mono_nl))

private fun formatCount(value: Int): String = "%,d".format(value)

private fun formatSeconds(ms: Long): String = "%.1fs".format(ms / 1000.0)

@Composable
internal fun TokenUsageSheet(
    summary: TokenUsageSummary,
    pending: Boolean,
    estimated: Boolean,
    onCompact: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val periods = hiltViewModel<TokenPeriodViewModel>().totals.collectAsState(initial = null).value
    fun count(value: Long?) = value?.let { "%,d".format(it) } ?: "—"
    val total = summary.totalInputTokens + summary.totalOutputTokens
    val cached = summary.cachedInputTokens.coerceIn(0, summary.totalInputTokens)
    val uncached = (summary.totalInputTokens - cached).coerceAtLeast(0)
    val cacheProgress = if (summary.totalInputTokens > 0) cached.toFloat() / summary.totalInputTokens else 0f
    val contextProgress = if (summary.contextBudget > 0) {
        summary.contextInputTokens.toFloat() / summary.contextBudget
    } else 0f
    val contextPercent = (contextProgress.coerceIn(0f, 1f) * 100).toInt()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.md),
            contentAlignment = Alignment.CenterEnd
        ) {
            Surface(
                modifier = Modifier.width(280.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = FeatherIcons.BarChart2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(Modifier.width(Spacing.sm))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.token_panel_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.token_panel_session_total),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = count(total.takeIf { it > 0 }),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = CodexMono,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                            Icon(
                                imageVector = FeatherIcons.X,
                                contentDescription = stringResource(R.string.common_close),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }

                    UsageCard {
                        UsageHeader(
                            icon = FeatherIcons.BarChart2,
                            title = stringResource(R.string.token_period_global),
                            value = stringResource(R.string.settings_token_stats_total)
                        )
                        StatRow(stringResource(R.string.settings_token_stats_period_today), count(periods?.today))
                        StatRow(stringResource(R.string.token_period_week), count(periods?.week))
                        StatRow(stringResource(R.string.token_period_month), count(periods?.month))
                    }

                    UsageCard {
                        UsageHeader(
                            icon = FeatherIcons.PieChart,
                            title = stringResource(R.string.token_panel_context),
                            value = when {
                                pending -> "…"
                                summary.contextBudget <= 0 -> "—"
                                estimated -> "≈$contextPercent%"
                                else -> "$contextPercent%"
                            }
                        )
                        if (pending) {
                            Text(stringResource(R.string.chat_context_usage_calculating), style = MaterialTheme.typography.bodySmall)
                        } else {
                            val budget = summary.contextBudget.takeIf { it > 0 }?.let(::formatCount) ?: "—"
                            val prefix = if (estimated) "≈" else ""
                            Text("$prefix${formatCount(summary.contextInputTokens)} / $budget", fontFamily = CodexMono,
                                style = MaterialTheme.typography.bodySmall)
                            if (summary.contextBudget > 0) {
                                UsageProgressBar(progress = contextProgress.coerceIn(0f, 1f), color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        androidx.compose.material3.TextButton(enabled = onCompact != null && !pending, onClick = {
                            onDismiss()
                            onCompact?.invoke()
                        }) { Text(stringResource(R.string.token_compact_active_thread)) }
                    }

                    UsageCard {
                        UsageHeader(
                            icon = FeatherIcons.Layers,
                            title = stringResource(R.string.token_panel_cache),
                            value = if (summary.totalInputTokens > 0) "%.1f%%".format(cacheProgress * 100) else "—"
                        )
                        UsageProgressBar(progress = cacheProgress, color = MaterialTheme.colorScheme.primary)
                        StatRow(
                            label = stringResource(R.string.token_panel_uncached),
                            value = count(uncached.takeIf { summary.totalInputTokens > 0 })
                        )
                        StatRow(
                            label = stringResource(R.string.token_panel_cache_read),
                            value = count(cached.takeIf { summary.totalInputTokens > 0 })
                        )
                        StatRow(
                            label = stringResource(R.string.token_panel_output),
                            value = count(summary.totalOutputTokens.takeIf { total > 0 })
                        )
                    }

                    UsageCard {
                        UsageHeader(
                            icon = FeatherIcons.BarChart2,
                            title = stringResource(R.string.token_panel_stats),
                            value = stringResource(R.string.token_panel_turns_steps, summary.turnCount, summary.stepCount)
                        )
                        StatRow(
                            label = stringResource(R.string.token_panel_calls),
                            value = formatCount(summary.callCount)
                        )
                        StatRow(
                            label = stringResource(R.string.token_panel_model_time),
                            value = formatSeconds(summary.modelDurationMs)
                        )
                        StatRow(
                            label = stringResource(R.string.token_panel_ttft),
                            value = summary.avgTtftMs?.let { formatSeconds(it.toLong()) } ?: "—"
                        )
                        StatRow(
                            label = stringResource(R.string.token_panel_tps),
                            value = summary.avgTps?.let { "$it tok/s" } ?: "—"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.semanticColors.cardSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content
        )
    }
}

@Composable
private fun UsageHeader(icon: ImageVector, title: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(Spacing.xs))
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMono, fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun UsageProgressBar(progress: Float, color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMono, fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
