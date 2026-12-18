package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing

private data class SlashPrompt(val command: String, val title: Int, val prompt: Int)

private val slashPrompts = listOf(
    SlashPrompt("/plan", R.string.codex_cmd_plan, R.string.codex_cmd_plan),
    SlashPrompt("/review", R.string.codex_cmd_review, R.string.codex_cmd_review),
    SlashPrompt("/goal", R.string.codex_cmd_goal, R.string.codex_cmd_goal),
    SlashPrompt("/project", R.string.chat_quick_project_title, R.string.chat_quick_prompt_project),
    SlashPrompt("/bug", R.string.chat_quick_bug_title, R.string.chat_quick_prompt_bug),
    SlashPrompt("/test", R.string.chat_quick_test_title, R.string.chat_quick_prompt_test),
    SlashPrompt("/diff", R.string.chat_quick_diff_title, R.string.chat_quick_prompt_diff)
)

@Composable
internal fun ChatSlashMenu(input: TextFieldValue, maxHeight: Dp, onDraft: (TextFieldValue) -> Unit) {
    if (!input.selection.collapsed) return
    val text = input.text
    val end = input.selection.start
    if (end == 0 || (end < text.length && !text[end].isWhitespace())) return
    val start = text.lastIndexOf('/', end - 1)
    if (start < 0 || (start > 0 && !text[start - 1].isWhitespace())) return
    val query = text.substring(start, end)
    val matches = slashPrompts.filter { it.command.startsWith(query, ignoreCase = true) }
    if (matches.isEmpty()) return

    Surface(
        modifier = Modifier.padding(bottom = Spacing.sm),
        shape = RoundedCornerShape(Radius.mdLarge),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState())) {
            Text(
                stringResource(R.string.chat_slash_hint),
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            matches.forEach { item ->
                val prompt = if (item.title == item.prompt) item.command + " " else stringResource(item.prompt)
                Row(
                    Modifier.fillMaxWidth().clickable {
                        onDraft(TextFieldValue(text.replaceRange(start, end, prompt), TextRange(start + prompt.length)))
                    }.padding(horizontal = Spacing.lg, vertical = Spacing.md)
                ) {
                    Text(item.command, Modifier.width(88.dp), color = MaterialTheme.colorScheme.primary)
                    Text(stringResource(item.title))
                }
            }
        }
    }
}
