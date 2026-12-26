package com.aicode.feature.agent.presentation.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.TokenStatsPalette
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AdaptiveModalBottomSheet
import compose.icons.FeatherIcons
import compose.icons.feathericons.BarChart2
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronUp
import compose.icons.feathericons.X

private val UsageMono = FontFamily(Font(R.font.jetbrains_mono_nl))

private fun count(value: Long?): String = value?.let { "%,d".format(it) } ?: "—"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TokenUsageSheet(
    source: TokenUsageSource,
    sessionId: String,
    running: Boolean,
    pending: Boolean,
    estimated: Boolean,
    onCompact: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val model: TokenPeriodViewModel = hiltViewModel()
    val periods by model.totals.collectAsStateWithLifecycle(initialValue = null)
    val external = source.externalMessages
    val usage = if (external != null) {
        remember(external, running) { SessionUsage(externalActivity(external, running), null) }
    } else key(sessionId) {
        remember(model, sessionId, running) { model.sessionUsage(sessionId, running) }
            .collectAsStateWithLifecycle(initialValue = null).value
    }
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.semanticColors.pageBackground
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Icon(FeatherIcons.BarChart2, null, tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.token_panel_title),
                Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = onDismiss) {
                Icon(FeatherIcons.X, stringResource(R.string.common_close))
            }
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.lg).padding(top = Spacing.sm, bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            val breakdown = usage?.breakdown(source)
            UsageOverview(usage, breakdown, external != null)
            ContextBudget(source, pending, estimated, onCompact, onDismiss)
            TokenBreakdown(breakdown)
            UsageCard {
                SectionTitle(stringResource(R.string.token_period_global))
                UsageRow(stringResource(R.string.settings_token_stats_period_today), count(periods?.today))
                UsageRow(stringResource(R.string.token_period_week), count(periods?.week))
                UsageRow(stringResource(R.string.token_period_month), count(periods?.month))
            }
        }
    }
}

@Composable
private fun UsageOverview(usage: SessionUsage?, breakdown: UsageBreakdown?, external: Boolean) {
    val activity = usage?.activity
    val colors = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    UsageCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (external) R.string.token_panel_loaded else R.string.token_panel_session_total),
                Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant
            )
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.token_panel_less else R.string.token_panel_details))
                Icon(if (expanded) FeatherIcons.ChevronUp else FeatherIcons.ChevronDown,
                    null, modifier = Modifier.size(Spacing.lg))
            }
        }
        if (usage == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            Text(
                count(breakdown?.total), fontFamily = UsageMono, color = colors.primary,
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold
            )
        }
        HorizontalDivider(color = MaterialTheme.semanticColors.subtleBorder)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Metric(stringResource(R.string.token_panel_turns), activity?.turns, Modifier.weight(1f))
            Metric(stringResource(R.string.token_panel_steps), activity?.steps, Modifier.weight(1f))
            Metric(stringResource(R.string.token_panel_records), usage?.records?.calls, Modifier.weight(1f))
        }
        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(stringResource(R.string.token_panel_count_help),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                HorizontalDivider(color = MaterialTheme.semanticColors.subtleBorder)
                UsageRow(stringResource(R.string.token_panel_elapsed),
                    activity?.elapsedMillis?.let(::formatTaskDuration) ?: "—")
                UsageRow(stringResource(R.string.settings_token_stats_avg_ttfb),
                    activity?.avgTtfbMillis?.let { "%.0f ms".format(it) } ?: "—")
                UsageRow(stringResource(R.string.settings_token_stats_output_rate),
                    activity?.tokensPerSecond?.let { "%.1f tok/s".format(it) } ?: "—")
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: Int?, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(count(value?.toLong()), fontFamily = UsageMono, style = MaterialTheme.typography.titleMedium)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ContextBudget(
    source: TokenUsageSource,
    pending: Boolean,
    estimated: Boolean,
    onCompact: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val budget = source.contextBudget.takeIf { it > 0 }
    val input = source.contextInput.coerceAtLeast(0)
    val ratio = source.contextProgress
    val prefix = if (estimated) "≈" else ""
    val accent = when {
        budget == null -> MaterialTheme.colorScheme.onSurfaceVariant
        ratio >= 1f -> MaterialTheme.colorScheme.error
        ratio >= 0.8f -> MaterialTheme.semanticColors.warning
        else -> MaterialTheme.colorScheme.primary
    }
    UsageCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(R.string.token_panel_context), Modifier.weight(1f))
            if (pending) {
                CircularProgressIndicator(Modifier.size(Spacing.lg), strokeWidth = 2.dp)
            } else {
                Text(source.contextPercent?.let { "$prefix$it%" } ?: "—",
                    color = accent, fontFamily = UsageMono, style = MaterialTheme.typography.titleMedium)
            }
        }
        if (pending) {
            Text(stringResource(R.string.chat_context_usage_calculating),
                style = MaterialTheme.typography.bodyMedium)
        } else {
            if (budget != null) {
                val filled by animateFloatAsState(ratio.coerceIn(0f, 1f), label = "context")
                Box(Modifier.fillMaxWidth().height(Spacing.sm).clip(CircleShape)
                    .background(MaterialTheme.semanticColors.mutedSurface)) {
                    Box(Modifier.fillMaxWidth(filled).fillMaxHeight().background(accent))
                }
            }
            Text("$prefix${count(input.toLong())} / ${count(budget?.toLong())}",
                fontFamily = UsageMono, style = MaterialTheme.typography.bodyMedium)
            if (budget != null) {
                val remaining = budget - input
                Text(stringResource(
                    if (remaining >= 0) R.string.token_panel_remaining else R.string.token_panel_over,
                    prefix + count(kotlin.math.abs(remaining.toLong()))
                ), style = MaterialTheme.typography.bodySmall,
                    color = if (remaining < 0) accent else MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(R.string.token_panel_unknown_budget),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        TextButton(
            modifier = Modifier.fillMaxWidth(),
            enabled = onCompact != null && !pending,
            onClick = {
                onDismiss()
                onCompact?.invoke()
            }
        ) { Text(stringResource(R.string.token_compact_active_thread)) }
    }
}

@Composable
private fun TokenBreakdown(data: UsageBreakdown?) {
    UsageCard {
        SectionTitle(stringResource(R.string.token_panel_breakdown))
        // 三段互斥，缓存读取已经包含在总输入中。
        if (data != null && data.total > 0) {
            Row(Modifier.fillMaxWidth().height(Spacing.sm).clip(CircleShape)) {
                fun fraction(amount: Long) = amount.toFloat() / data.total
                if (data.uncached > 0) Spacer(Modifier.weight(fraction(data.uncached))
                    .fillMaxHeight().background(TokenStatsPalette.Input))
                if (data.cached > 0) Spacer(Modifier.weight(fraction(data.cached))
                    .fillMaxHeight().background(TokenStatsPalette.Cache))
                if (data.output > 0) Spacer(Modifier.weight(fraction(data.output))
                    .fillMaxHeight().background(TokenStatsPalette.Output))
            }
        }
        UsageRow(stringResource(R.string.token_panel_uncached), count(data?.uncached), TokenStatsPalette.Input)
        UsageRow(stringResource(R.string.token_panel_cache_read), count(data?.cached), TokenStatsPalette.Cache)
        UsageRow(stringResource(R.string.token_panel_output), count(data?.output), TokenStatsPalette.Output)
        HorizontalDivider(color = MaterialTheme.semanticColors.subtleBorder)
        UsageRow(stringResource(R.string.token_panel_input_total), count(data?.input))
        UsageRow(stringResource(R.string.settings_token_stats_cache_hit_rate),
            data?.cacheRate?.let { "%.1f%%".format(it) } ?: "—")
    }
}

@Composable
private fun UsageCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.xl),
        color = MaterialTheme.semanticColors.cardSurface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            content = content)
    }
}

@Composable
private fun SectionTitle(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun UsageRow(label: String, value: String, dot: Color? = null) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        if (dot != null) Box(Modifier.size(Spacing.sm).background(dot, CircleShape))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontFamily = UsageMono, style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium)
    }
}
