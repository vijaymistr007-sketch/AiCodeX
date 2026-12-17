package com.aicode.feature.settings.presentation.component

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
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

/**
 * 「Codex 登录」设置页：账号状态、设备码登录、额度与 CLI 安装。
 */
@Composable
fun CodexAccountSection(
    viewModel: CodexAccountViewModel = hiltViewModel()
) {
    val detection by viewModel.detection.collectAsStateWithLifecycle()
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
                title = stringResource(R.string.codex_login_cli),
                subtitle = when {
                    detection == null -> stringResource(R.string.codex_login_loading)
                    detection?.installed == true -> detection?.version
                        ?: stringResource(R.string.codex_login_installed)
                    else -> stringResource(R.string.codex_login_missing)
                },
                trailing = {
                    if (detection?.installed == true) {
                        Text(
                            text = stringResource(R.string.codex_login_installed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        AgentActionButton(
                            text = stringResource(R.string.codex_login_install),
                            onClick = { viewModel.install() },
                            enabled = !busy
                        )
                    }
                }
            )
            if (detection?.installed == false) {
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.Info,
                    title = stringResource(R.string.codex_login_install_hint),
                    subtitle = detection?.error
                )
            }
        }

        SettingsGroupHeader(text = stringResource(R.string.codex_login_account_title))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.User,
                title = stringResource(R.string.codex_login_status),
                subtitle = when {
                    loading -> stringResource(R.string.codex_login_loading)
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
            } else if (!loading) {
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
                    subtitle = info.authUrl ?: "-",
                    trailing = {
                        info.authUrl?.let { url ->
                            Row {
                                AgentActionButton(
                                    text = stringResource(R.string.codex_login_copy_link),
                                    onClick = { copyText(url, "authUrl") }
                                )
                                AgentActionButton(
                                    text = stringResource(R.string.codex_login_open_link),
                                    onClick = { openLink(url) }
                                )
                            }
                        }
                    }
                )
                SettingsDivider()
                SettingsRow(
                    icon = FeatherIcons.Info,
                    title = stringResource(R.string.codex_login_login_id),
                    subtitle = info.loginId ?: "-"
                )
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

        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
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
