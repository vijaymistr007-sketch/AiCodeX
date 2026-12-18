package com.aicode.feature.agent.presentation.notification

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.aicode.MainActivity
import com.aicode.R
import com.aicode.feature.agent.domain.codex.CodexApprovalManager
import com.aicode.feature.settings.data.repository.ApprovalNotificationSettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 授权审批通知：AI 在后台阻塞等待用户确认（工具授权 / askUserQuestion 提问 / 退出 PLAN 计划审批）时弹出。
 *
 * 多会话聚合为一条通知；仅在 App 处于后台且开关开启时展示，回到前台或全部解决后立即撤销。
 * 与 [AgentLiveNotificationManager] 的静默常驻通知不同，本通知需要弹窗+声音提醒用户处理。
 */
@Singleton
class AgentApprovalNotificationManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    settings: ApprovalNotificationSettingsRepository,
    codex: CodexApprovalManager
) {
    enum class ApprovalKind { PERMISSION, QUESTION, PLAN, CODEX }

    /** 一个等待用户审批的会话在通知里的展示信息。 */
    data class PendingApproval(
        val sessionId: String,
        val sessionTitle: String,
        val label: String,
        val kind: ApprovalKind,
        val requestId: String?
    )

    private companion object {
        const val CHANNEL_ID = "agent_approval"
        const val NOTIFICATION_ID = 1003
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val approvals = MutableStateFlow<List<PendingApproval>>(emptyList())

    init {
        scope.launch {
            combine(
                approvals,
                codex.pendingRequests,
                settings.enabledFlow,
                ProcessLifecycleOwner.get().lifecycle.currentStateFlow
            ) { other, requests, enabled, state ->
                if (!enabled || state.isAtLeast(Lifecycle.State.STARTED)) {
                    emptyList()
                } else {
                    other + requests.distinctBy { it.sessionId }.map {
                        PendingApproval(it.sessionId, "Codex", it.title, ApprovalKind.CODEX, it.id.toString())
                    }
                }
            }.distinctUntilChanged().collect { render(it) }
        }
    }

    fun update(pending: List<PendingApproval>) {
        approvals.value = pending
    }

    /** 立即撤销（开关关闭、全部解决等）。 */
    fun dismiss() {
        approvals.value = emptyList()
    }

    private fun render(pending: List<PendingApproval>) {
        val manager = NotificationManagerCompat.from(context)
        if (pending.isEmpty()) {
            manager.cancel(NOTIFICATION_ID)
            return
        }
        val openAppIntent = MainActivity.sessionPendingIntent(context, pending.first().sessionId)
        val title = if (pending.size == 1) {
            context.getString(R.string.notification_approval_title)
        } else {
            context.getString(R.string.notification_approval_multi_title, pending.size)
        }
        val body = pending.joinToString("\n") { "${it.sessionTitle} · ${it.label}" }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openAppIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
    }
}
