package com.aicode.feature.settings.presentation.component

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.feature.agent.presentation.component.AgentActionButton
import com.aicode.feature.settings.presentation.CodexAccountViewModel
import com.aicode.feature.settings.presentation.CodexAccountViewModel.Probe
import com.aicode.feature.settings.presentation.CodexCliUpdateViewModel
import com.aicode.feature.settings.presentation.CodexCliUpdateViewModel.Phase
import com.aicode.feature.settings.presentation.CodexRateWindow
import compose.icons.FeatherIcons
import compose.icons.feathericons.BarChart2
import compose.icons.feathericons.Info
import compose.icons.feathericons.Key
import compose.icons.feathericons.Link
import compose.icons.feathericons.LogIn
import compose.icons.feathericons.LogOut
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Shield
import compose.icons.feathericons.Smartphone
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.User
import compose.icons.feathericons.Zap
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val bundledNotes = """
    ## 终端交互（TUI 专用）
    - 先按 Ctrl+X 再按 o，隐藏两侧栏并保留草稿。
    - 选择模式下可用 Vim 键位复制文本，按 Enter 打开链接。
    - 可逐条展开分组命令，/mcp login 支持补全服务器名。
    ## 安全与稳定性
    - 取消沙箱限制后重试命令需要单独批准。通过符号链接访问目录仍遵守只读限制。
    - MCP 临时启动失败后可在后续轮次恢复。修复云端会话重连后回复重复或缺失的问题。
    ## 搜索与性能
    - Linux ARM64 随附静态链接的 ripgrep，支持在 Alpine 搜索文件。
    - 减少启动时的重复 Git 操作，跨模型请求复用 HTTP 连接。
""".trimIndent()

@Composable
private fun CliNotes(title: String, notes: String) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    SettingsRow(
        icon = FeatherIcons.Info,
        title = title,
        onClick = { expanded = !expanded },
        trailing = {
            Text(if (expanded) "收起" else "展开", color = MaterialTheme.colorScheme.primary)
        }
    )
    if (!expanded) return
    Column(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
        if (notes.isBlank()) Text(stringResource(R.string.codex_cli_no_notes))
        for (raw in notes.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val heading = line.trimStart('#').trimStart()
            if (line.startsWith('#') && line.trimStart('#').startsWith(' ')) {
                if (heading.equals("Changelog", ignoreCase = true)) {
                    CliNotes("完整变更记录", notes.substringAfter(raw).trim())
                    break
                }
                Text(
                    heading, modifier = Modifier.padding(vertical = Spacing.sm),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary
                )
            } else {
                Text(
                    line.replaceFirst(Regex("^[-*] +"), "• ").replace("`", ""),
                    modifier = Modifier.padding(bottom = Spacing.sm),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * 「Codex 登录」设置页：账号状态、设备码登录、额度与 CLI 安装。
 */
@Composable
fun CodexAccountSection(
    viewModel: CodexAccountViewModel = hiltViewModel(),
    updates: CodexCliUpdateViewModel = hiltViewModel()
) {
    val update by updates.state.collectAsStateWithLifecycle()
    val detection by viewModel.detection.collectAsStateWithLifecycle()
    val probe by viewModel.probe.collectAsStateWithLifecycle()
    val account by viewModel.account.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val login by viewModel.login.collectAsStateWithLifecycle()
    val rateLimits by viewModel.rateLimits.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val copySuccess = stringResource(R.string.common_copy_success)
    val openLinkFailed = stringResource(R.string.common_open_link_failed)

    fun copyText(text: String, label: String) {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
        }
        Toast.makeText(context, copySuccess, Toast.LENGTH_SHORT).show()
    }

    fun openLink(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(context, openLinkFailed, Toast.LENGTH_SHORT).show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Spacing.xl)
    ) {
        SettingsGroupHeader(text = stringResource(R.string.codex_login_title))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Terminal,
                title = stringResource(R.string.codex_builtin_title),
                subtitle = when {
                    detection == null && !loading -> stringResource(R.string.codex_login_unknown)
                    detection == null -> stringResource(R.string.codex_login_loading)
                    detection?.installed == true -> when (update.phase) {
                        Phase.Available -> stringResource(R.string.codex_cli_available, update.release?.version.orEmpty())
                        Phase.Latest -> stringResource(R.string.codex_cli_latest)
                        Phase.Updated -> stringResource(R.string.codex_cli_updated)
                        Phase.CheckFailed -> stringResource(R.string.codex_cli_check_failed)
                        Phase.InstallFailed -> stringResource(R.string.codex_cli_install_failed)
                        else -> stringResource(R.string.codex_login_installed)
                    }
                    else -> stringResource(R.string.codex_builtin_missing)
                },
                trailing = {
                    if (detection?.installed == false) {
                        AgentActionButton(
                            text = stringResource(R.string.codex_builtin_repair),
                            onClick = { viewModel.install() },
                            enabled = !busy && !update.busy
                        )
                    } else if (detection?.installed == true) {
                        AgentActionButton(
                            text = stringResource(when (update.phase) {
                                Phase.Checking -> R.string.codex_cli_checking
                                Phase.Installing -> R.string.codex_cli_installing
                                Phase.Available -> R.string.codex_cli_install
                                Phase.CheckFailed, Phase.InstallFailed -> R.string.common_retry
                                else -> R.string.codex_cli_check
                            }),
                            onClick = { updates.perform(update) },
                            enabled = !busy && !update.busy
                        )
                    }
                }
            )
            if (detection?.installed == false) {
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.Info,
                    title = stringResource(R.string.codex_builtin_hint)
                )
            }
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.Info,
                title = "实际安装版本",
                subtitle = when {
                    detection?.installed == false -> "未安装"
                    detection == null && loading -> stringResource(R.string.codex_login_loading)
                    else -> detection?.version?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.codex_login_unknown)
                }
            )
            SettingsDivider()
            val doctor by viewModel.doctor.collectAsStateWithLifecycle()
            SettingsRow(
                icon = FeatherIcons.Terminal,
                title = "CLI Doctor · 环境检测",
                subtitle = doctor.summary ?: "检查内置 CLI 和基础工具",
                enabled = !doctor.running,
                onClick = viewModel::runDoctor,
                trailing = {
                    Text(
                        when {
                            doctor.running -> "检测中…"
                            doctor.summary == null -> "开始检测"
                            else -> "重试"
                        },
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            )
            CliNotes("内置 0.179.0 · 中文更新摘要", bundledNotes)
            if (detection?.installed == true) {
                update.release?.let { release ->
                    SettingsDivider()
                    CliNotes("官方 ${release.version} · 英文更新说明", release.notes)
                }
            }
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.Link,
                title = stringResource(R.string.codex_check_connection),
                subtitle = stringResource(when (probe) {
                    Probe.IDLE -> R.string.codex_check_idle
                    Probe.CHECKING -> R.string.codex_login_loading
                    Probe.FAILED -> R.string.codex_check_failed
                    Probe.INVALID_ACCOUNT, Probe.VERIFIED -> R.string.codex_check_ok
                })
            )
        }

        SettingsGroupHeader(text = stringResource(R.string.codex_login_account_title))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.User,
                title = stringResource(R.string.codex_login_status),
                subtitle = when {
                    loading -> stringResource(R.string.codex_login_loading)
                    login != null -> stringResource(R.string.codex_login_pending)
                    probe != Probe.VERIFIED -> stringResource(R.string.codex_login_unknown)
                    account != null -> stringResource(R.string.codex_login_signed_in)
                    else -> stringResource(R.string.codex_login_signed_out)
                },
                trailing = {
                    AgentActionButton(
                        text = stringResource(R.string.codex_login_refresh),
                        onClick = { viewModel.refresh() },
                        enabled = !busy
                    )
                }
            )
            if (account != null) {
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.User,
                    title = stringResource(R.string.codex_login_account),
                    subtitle = account?.email ?: account?.type
                        ?: stringResource(R.string.codex_login_unknown)
                )
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.Shield,
                    title = stringResource(R.string.codex_login_plan),
                    subtitle = account?.planType ?: stringResource(R.string.codex_login_unknown)
                )
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.Key,
                    title = stringResource(R.string.codex_login_type),
                    subtitle = account?.type ?: stringResource(R.string.codex_login_unknown)
                )
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.LogOut,
                    title = stringResource(R.string.codex_login_logout),
                    onClick = { viewModel.logout() },
                    enabled = !busy
                )
            } else if (!loading && login == null && probe == Probe.VERIFIED) {
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.LogIn,
                    title = stringResource(R.string.codex_login_authorize),
                    subtitle = stringResource(R.string.codex_login_account_hint),
                    onClick = { viewModel.login() },
                    enabled = !busy
                )
            }
        }

        login?.let { info ->
            SettingsGroupHeader(text = stringResource(R.string.codex_login_pending))
            SettingsGroup {
                SettingsRow(
                    icon = FeatherIcons.Smartphone,
                    title = stringResource(R.string.codex_login_code),
                    subtitle = info.deviceCode ?: "-",
                    trailing = {
                        info.deviceCode?.let { code ->
                            AgentActionButton(
                                text = stringResource(R.string.codex_login_copy_code),
                                onClick = { copyText(code, "deviceCode") }
                            )
                        }
                    }
                )
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.Link,
                    title = stringResource(R.string.codex_login_link),
                    subtitle = info.authUrl
                )
                info.authUrl?.let { url ->
                    SettingsDivider()
                    SettingsRow(
                        icon = FeatherIcons.Link,
                        title = stringResource(R.string.codex_login_open_link),
                        onClick = { openLink(url) },
                        trailing = {
                            AgentActionButton(
                                text = stringResource(R.string.codex_login_copy_link),
                                onClick = { copyText(url, "authUrl") }
                            )
                        }
                    )
                }
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.LogOut,
                    title = stringResource(R.string.codex_login_cancel),
                    onClick = { viewModel.cancelLogin() },
                    enabled = !busy
                )
            }
            Text(
                text = stringResource(R.string.codex_login_code_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            )
        }

        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            )
        }
        if (account == null) return@Column
        SettingsGroupHeader(text = stringResource(R.string.codex_login_quota_title))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.RefreshCw,
                title = stringResource(R.string.codex_login_refresh_quota),
                onClick = { viewModel.refreshRateLimits() },
                enabled = !busy
            )
            rateLimits?.let { limits ->
                limits.planType?.let { plan ->
                    SettingsDivider()
                    SettingsRow(
                        icon = FeatherIcons.Shield,
                        title = stringResource(R.string.codex_login_plan),
                        subtitle = plan
                    )
                }
                limits.windows.forEach { window ->
                    SettingsDivider()
                    SettingsRow(
                        icon = FeatherIcons.BarChart2,
                        title = rateWindowLabel(window.key),
                        subtitle = rateWindowSubtitle(window)
                    )
                }
                limits.credits?.let { credits ->
                    SettingsDivider()
                    SettingsRow(
                        icon = FeatherIcons.Zap,
                        title = stringResource(R.string.codex_login_credits),
                        subtitle = credits
                    )
                }
            }
        }
        if (rateLimits == null) {
            Text(
                text = stringResource(R.string.codex_login_no_quota),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            )
        }

    }
}

@Composable
private fun rateWindowLabel(key: String): String = stringResource(
    if (key == "primary") R.string.codex_login_primary else R.string.codex_login_secondary
)

@Composable
private fun rateWindowSubtitle(window: CodexRateWindow): String {
    val parts = mutableListOf<String>()
    window.usedPercent?.let { parts.add(stringResource(R.string.codex_login_used, it)) }
    window.windowMinutes?.let { minutes ->
        parts.add(
            if (minutes >= 60 && minutes % 60 == 0) {
                stringResource(R.string.codex_login_hours, minutes / 60)
            } else {
                stringResource(R.string.codex_login_minutes, minutes)
            }
        )
    }
    window.resetsAt?.let { timestamp ->
        val millis = if (timestamp < 10_000_000_000L) timestamp * 1000 else timestamp
        val formatted = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
        parts.add(stringResource(R.string.codex_login_reset) + " " + formatted)
    }
    return parts.joinToString(" · ")
}
