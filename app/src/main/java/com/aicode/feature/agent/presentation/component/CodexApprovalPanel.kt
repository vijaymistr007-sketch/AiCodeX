package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.domain.codex.CodexApprovalDecision
import com.aicode.feature.agent.domain.codex.PendingCodexApproval

/**
 * Codex 审批面板：命令执行 / 文件修改 / 权限请求，用户选 accept / decline / cancel。
 * 风格对齐 [ToolPermissionPanel]（内联 Surface，悬浮在输入框上方）。
 */
@Composable
internal fun CodexApprovalPanel(
    request: PendingCodexApproval,
    onDecision: (CodexApprovalDecision) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(Radius.md),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(Spacing.md)) {
            Text(
                text = request.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = request.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(Spacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AgentActionButton(
                    text = "拒绝",
                    onClick = { onDecision(CodexApprovalDecision.DECLINE) }
                )
                Spacer(Modifier.width(Spacing.sm))
                AgentActionButton(
                    text = "本会话允许",
                    onClick = { onDecision(CodexApprovalDecision.ACCEPT_FOR_SESSION) }
                )
                Spacer(Modifier.width(Spacing.sm))
                AgentActionButton(
                    text = "允许",
                    onClick = { onDecision(CodexApprovalDecision.ACCEPT) }
                )
            }
        }
    }
}
