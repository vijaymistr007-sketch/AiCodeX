package com.aicode.feature.agent.presentation.run

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.aicode.MainActivity
import com.aicode.R
import com.aicode.core.util.FileLogger
import com.aicode.core.util.AILogger
import com.aicode.core.util.formatCostUsd
import com.aicode.core.util.toUserMessage
import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
import com.aicode.feature.agent.data.local.entity.LlmCallRecordEntity
import com.aicode.feature.agent.domain.codex.CodexApprovalManager
import com.aicode.feature.agent.domain.codex.PendingCodexApproval
import com.aicode.feature.agent.domain.codex.CodexBackend
import com.aicode.feature.agent.domain.codex.CodexEvent
import com.aicode.feature.agent.domain.codex.CodexException
import com.aicode.feature.agent.domain.codex.CodexSummary
import com.aicode.feature.agent.domain.codex.CodexSession
import com.aicode.feature.agent.domain.codex.CodexApprovalDecision
import com.aicode.feature.agent.domain.codex.CodexPermissionRules
import com.aicode.feature.agent.domain.codex.CodexBrowserTool
import com.aicode.feature.agent.domain.codex.CodexChildProgress
import com.aicode.feature.agent.domain.codex.CodexTeamLog
import com.aicode.feature.agent.presentation.teamRequestText
import com.aicode.feature.agent.domain.model.TEAM_WORKFLOW
import kotlinx.serialization.encodeToString
import com.aicode.feature.agent.domain.codex.CodexSandboxFailures
import com.aicode.feature.agent.domain.codex.CodexRootTool
import com.aicode.feature.agent.domain.codex.CodexWorkspaceRead
import com.aicode.feature.agent.domain.codex.CodexMcpBridge
import com.aicode.feature.agent.domain.shizuku.RootAccessManager
import com.aicode.feature.agent.domain.shizuku.RootExecutionMode
import com.aicode.feature.agent.domain.shizuku.RootWorkspaceCommandPolicy
import com.aicode.feature.agent.domain.permission.PermissionDecision
import com.aicode.feature.agent.domain.permission.PermissionRulesRepository
import com.aicode.feature.agent.domain.codex.declined
import com.aicode.feature.agent.domain.codex.mcpDisplay
import com.aicode.feature.agent.domain.codex.mcpProgressText
import com.aicode.feature.agent.domain.codex.codexPlan
import com.aicode.feature.agent.domain.codex.codexDisplayText
import com.aicode.feature.agent.domain.codex.hookProgress
import com.aicode.feature.agent.domain.codex.agentProgress
import com.aicode.feature.agent.domain.codex.reply
import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import com.aicode.feature.agent.domain.container.ExecutionBackend
import com.aicode.feature.agent.domain.container.ExecutionBackendRegistry
import com.aicode.feature.agent.domain.container.BackendExecutionContext
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.model.AgentMessage
import com.aicode.feature.agent.domain.model.AgentMode
import com.aicode.feature.agent.domain.model.ContextUsageEstimate
import com.aicode.feature.agent.domain.model.GoalStatus
import com.aicode.feature.agent.domain.session.AgentChatRequest
import com.aicode.feature.agent.domain.session.AgentChatRequestBus
import com.aicode.feature.agent.domain.session.AgentRunStateStore
import com.aicode.feature.agent.domain.session.MessagePersistenceUseCase
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.domain.tool.browser.BrowserWorkspaceToken
import com.aicode.feature.agent.presentation.AgentAttachment
import com.aicode.feature.agent.presentation.AgentUIState
import com.aicode.feature.agent.presentation.BACKGROUND_NOTIFICATION_PREFIX
import com.aicode.feature.agent.presentation.COMPACTION_FAILURE_TOOL_NAME
import com.aicode.feature.agent.presentation.KeySwitchState
import com.aicode.feature.agent.presentation.LlmCallEvent
import com.aicode.feature.agent.presentation.MessageRole
import com.aicode.feature.agent.presentation.WorkflowStatus
import com.aicode.feature.agent.presentation.hasVisibleContent
import com.aicode.feature.agent.presentation.QueueDelivery
import com.aicode.feature.agent.presentation.QueuedRequest
import com.aicode.feature.agent.presentation.RetryState
import com.aicode.feature.agent.presentation.RequestQueueState
import com.aicode.feature.agent.presentation.RunningToolOutput
import com.aicode.feature.agent.presentation.StreamingAssistantMessage
import com.aicode.feature.agent.presentation.SubAgentCardState
import com.aicode.feature.agent.presentation.SubAgentCardStatus
import com.aicode.feature.agent.presentation.component.formatTokenCount
import com.aicode.feature.agent.presentation.notification.AgentApprovalNotificationManager
import com.aicode.feature.agent.presentation.notification.AgentApprovalNotificationManager.ApprovalKind
import com.aicode.feature.agent.presentation.notification.AgentLiveNotificationManager
import com.aicode.feature.agent.presentation.component.toolRunningLabelRes
import com.aicode.feature.settings.data.repository.AgentEngineSettingsRepository
import com.aicode.feature.settings.data.repository.AgentSoundSettingsRepository
import com.aicode.feature.plugin.runtime.PluginObservationEvents
import com.aicode.feature.settings.data.repository.ApprovalNotificationSettingsRepository
import com.aicode.feature.settings.data.repository.GeneralSettingsRepository
import com.aicode.feature.settings.data.repository.KeepaliveSettingsRepository
import com.aicode.feature.settings.data.repository.LiveNotificationSettingsRepository
import com.aicode.feature.terminal.domain.TerminalKeepaliveService
import com.aicode.feature.terminal.domain.TerminalSessionManager
import com.aicode.feature.terminal.domain.TerminalSessionProvider
import com.aicode.feature.workspace.data.repository.WorkspaceRepository
import com.aicode.feature.workspace.domain.model.Workspace
import com.aicode.feature.workspace.domain.model.WorkspaceRef
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** 一轮思考耗时：UI 内存态，由聊天页收到后写入自己的 map。 */
data class ReasoningDurationEvent(val messageId: String, val durationMs: Long)

sealed interface RewindContextUsage {
    class Calculating : RewindContextUsage
    data class Ready(
        val estimate: ContextUsageEstimate,
        val workspaceRef: WorkspaceRef?,
        val workspacePath: String
    ) : RewindContextUsage
}

/** Codex 一轮中正在执行的工具项：把增量输出实时刷新到同一条 TOOL 消息。 */
private class CodexToolState(
    val itemId: String,
    val msgId: String,
    val toolName: String,
    var toolArgs: String
) {
    private val output = StringBuilder()
    private val refresh = CodexStreamRefresh()
    private var tail: StringBuilder? = null

    fun append(delta: String): Boolean {
        val remaining = MessagePersistenceUseCase.MAX_CONTENT_BYTES - output.length
        if (remaining < delta.length) {
            // Keep live output moving even after the persisted prefix reaches its limit.
            val window = tail ?: StringBuilder(output.takeLast(8192)).also { tail = it }
            window.append(delta, maxOf(0, delta.length - 8192), delta.length)
            if (window.length > 16_384) window.delete(0, window.length - 8192)
        }
        if (remaining > 0) output.append(delta, 0, minOf(remaining, delta.length))
        return refresh.ready(System.nanoTime() / 1_000_000L, output.length)
    }

    fun preview(): RunningToolOutput {
        val live = tail ?: output
        return RunningToolOutput(msgId, live.substring(maxOf(0, live.length - 8192)), toolName, toolArgs)
    }

    fun result() = if (tail != null) output.toString() + MessagePersistenceUseCase.CONTENT_TRUNCATED_MARKER else output.toString()
}

/** 一次会话运行固定下来的执行后端与工作区。 */
private data class RunContext(
    val backend: ExecutionBackend,
    val workspace: Workspace,
    val browserToken: BrowserWorkspaceToken?
) {
    val workspacePath: String get() = workspace.path
}

/**
 * 进程级 AI 执行器：承载 agent 运行态与执行协程，不随 Activity 重建销毁。
 *
 * 聊天页在 Activity 重建后通过 ViewModel 重新订阅这里的 StateFlow，接上进行中的流式输出与工具进度；
 * 进程被杀时运行态随之丢失（不在本类处理）。
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@Singleton
class AgentRunManager @Inject constructor(
    private val agentMessageDao: AgentMessageDao,
    private val chatSessionDao: ChatSessionDao,
    private val containerEngine: LinuxContainerEngine,
    private val executionBackendRegistry: ExecutionBackendRegistry,
    private val sessionUseCase: SessionUseCase,
    private val rewindFiles: com.aicode.feature.workspace.domain.FileAccessProvider,
    private val messagePersistenceUseCase: MessagePersistenceUseCase,
    private val agentChatRequestBus: AgentChatRequestBus,
    private val agentRunStateStore: AgentRunStateStore,
    private val terminalSessionManager: TerminalSessionManager,
    private val terminalSessionProvider: TerminalSessionProvider,
    private val agentSoundSettings: AgentSoundSettingsRepository,
    private val generalSettingsRepository: GeneralSettingsRepository,
    private val keepaliveSettings: KeepaliveSettingsRepository,
    private val liveNotificationSettings: LiveNotificationSettingsRepository,
    private val agentLiveNotificationManager: AgentLiveNotificationManager,
    private val approvalNotificationSettings: ApprovalNotificationSettingsRepository,
    private val agentApprovalNotificationManager: AgentApprovalNotificationManager,
    private val pluginObservations: PluginObservationEvents,
    private val workspaceRepository: WorkspaceRepository,
    private val agentEngineSettings: AgentEngineSettingsRepository,
    private val permissionRulesRepository: PermissionRulesRepository,
    private val rootAccessManager: RootAccessManager,
    private val codexBackend: CodexBackend,
    private val codexApprovalManager: CodexApprovalManager,
    private val codexBrowser: dagger.Lazy<CodexBrowserExecutor>,
    private val codexPlugins: dagger.Lazy<CodexPluginBridge>,
    private val llmCallRecordDao: LlmCallRecordDao,
    @ApplicationContext private val context: Context
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal val memberActions = TeamMemberActions(scope)

    internal fun submitMemberAction(sessionId: String, threadId: String, turnId: String?, name: String, stop: Boolean) {
        memberActions.submit(sessionId to threadId, turnId, stop) { text ->
            check(sessionUseCase.getSessionById(sessionId)?.workflowId == TEAM_WORKFLOW)
            when {
                stop -> {
                    codexBackend.teamInterrupt(sessionId, threadId, requireNotNull(turnId))
                    MemberDelivery.StopRequested
                }
                turnId == null -> {
                    enqueueAgentRequest("@$name $text", targetSessionId = sessionId, teamTarget = threadId)
                    MemberDelivery.Relayed
                }
                else -> {
                    codexBackend.teamSteer(sessionId, threadId, turnId, text)
                    try {
                        val entry = CodexTeamLog(threadId, "user", "", text, System.currentTimeMillis(), turnId)
                        messagePersistenceUseCase.persist(sessionId, MessageRole.TOOL, Json.encodeToString(entry),
                            toolName = "codex.team.log", toolArgs = threadId, isContextExcluded = true)
                        MemberDelivery.Delivered
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        MemberDelivery.DeliveredWithoutLog
                    }
                }
            }
        }
    }

    private val fileSnapshots = ConcurrentHashMap<String, Map<String, Pair<String, CodexRewind>>>()
    private val rewindSnapshots = java.util.concurrent.ConcurrentHashMap<String, CodexRewind>()

    internal suspend fun forgetCodexSession(sessionId: String) {
        rewindSnapshots.remove(sessionId)
        fileSnapshots.remove(sessionId)
        codexBackend.forgetSession(sessionId)
    }

    internal fun fileTargets(sessionId: String, messageId: String) = fileSnapshots[sessionId].orEmpty()
        .filterValues { it.second.messageId == messageId }.mapValues { it.value.first }

    internal suspend fun restoreFile(sessionId: String, messageId: String, path: String): Boolean = withContext(Dispatchers.IO) {
        val files = fileSnapshots[sessionId] ?: return@withContext false
        val snapshot = files[path]?.second ?: return@withContext false
        val session = sessionUseCase.getSessionById(sessionId) ?: return@withContext false
        if (snapshot.messageId != messageId || !snapshot.restore(rewindFiles, session.workspacePath)) return@withContext false
        fileSnapshots.replace(sessionId, files, files - path)
        rewindSnapshots.remove(sessionId)
        true
    }

    internal fun hasSnapshot(sessionId: String, messageId: String) =
        rewindSnapshots[sessionId]?.messageId == messageId

    internal suspend fun restoreSnapshot(sessionId: String, messageId: String): Boolean = withContext(Dispatchers.IO) {
        val snapshot = rewindSnapshots[sessionId] ?: return@withContext false
        val session = sessionUseCase.getSessionById(sessionId) ?: return@withContext false
        if (snapshot.messageId != messageId || !snapshot.restore(rewindFiles, session.workspacePath)) return@withContext false
        rewindSnapshots.remove(sessionId, snapshot)
        fileSnapshots.remove(sessionId)
        true
    }

    private val sessionJobs = ConcurrentHashMap<String, Job>()
    private val externalSessionIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val commandJobs = ConcurrentHashMap<String, Job>()
    private val localJobs = mutableMapOf<String, MutableSet<Job>>()
    private val rewindingSessions = MutableStateFlow<Set<String>>(emptySet())

    /**
     * 已点「停止」但 job 尚未真正退出的会话。
     *
     * 用户停止时 UI 立刻切到 Idle（见 [stopAgentSession]），准入判定却不能跟着立刻放行——
     * 旧 job 的 finally 还在落库，放行新 run 会重现「同会话并发多个 run」（issue #81）。
     * 这段真空期里进来的请求照常入队，但由 [processNextInQueue] 在旧 job 结束时立刻消费，
     * 队列面板据此展示「正在停止上一轮」而不是常规排队，避免用户误以为消息被丢弃。
     */
    private val _cancellingSessions = MutableStateFlow<Set<String>>(emptySet())
    val cancellingSessions: StateFlow<Set<String>> = _cancellingSessions.asStateFlow()

    // 准入和登记共用 sessionJobs 锁，回滚持有占用直到旧任务退出并提交截断。
    private fun isSessionBusy(sessionId: String): Boolean =
        sessionJobs.containsKey(sessionId) || sessionId in _runningCommandSessions.value ||
            sessionId in rewindingSessions.value

    private fun trackLocalJob(sessionId: String, job: Job) {
        localJobs.getOrPut(sessionId) { mutableSetOf() }.add(job)
        job.invokeOnCompletion {
            synchronized(sessionJobs) {
                localJobs[sessionId]?.let { jobs ->
                    jobs.remove(job)
                    if (jobs.isEmpty()) localJobs.remove(sessionId)
                }
            }
        }
    }
    private val chatRequestConsumerId = UUID.randomUUID().toString()
    private val goalEmptyTurnCounts = ConcurrentHashMap<String, Int>()

    private val wakeLock by lazy {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AiCode:AgentWorkflow")
            .apply { setReferenceCounted(false) }
    }

    @Volatile
    private var userKeepaliveEnabled = false

    private var wakeLockRenewJob: Job? = null

    @Volatile
    private var started = false

    private val _agentStates = MutableStateFlow<Map<String, AgentUIState>>(emptyMap())
    val agentStates: StateFlow<Map<String, AgentUIState>> = _agentStates.asStateFlow()

    private val _completedSessions = MutableStateFlow<Set<String>>(emptySet())
    val completedSessions: StateFlow<Set<String>> = _completedSessions.asStateFlow()

    private val _subAgentCards = MutableStateFlow<Map<String, SubAgentCardState>>(emptyMap())
    val subAgentCards: StateFlow<Map<String, SubAgentCardState>> = _subAgentCards.asStateFlow()

    private val _runningTools = MutableStateFlow<Map<String, Map<String, RunningToolOutput>>>(emptyMap())
    val runningTools: StateFlow<Map<String, Map<String, RunningToolOutput>>> = _runningTools.asStateFlow()

    private val _preparingTools = MutableStateFlow<Map<String, String>>(emptyMap())
    val preparingTools: StateFlow<Map<String, String>> = _preparingTools.asStateFlow()

    private val _compactingSessions = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val compactingSessions: StateFlow<Map<String, Boolean>> = _compactingSessions.asStateFlow()
    private val _compactionFailedSessions = MutableStateFlow<Set<String>>(emptySet())

    private val _rewindContextUsages = MutableStateFlow<Map<String, RewindContextUsage>>(emptyMap())
    val rewindContextUsages: StateFlow<Map<String, RewindContextUsage>> = _rewindContextUsages.asStateFlow()

    private val _llmCallEvents = MutableSharedFlow<LlmCallEvent>(extraBufferCapacity = 16)
    val llmCallEvents: SharedFlow<LlmCallEvent> = _llmCallEvents.asSharedFlow()

    private val _reasoningDurationEvents = MutableSharedFlow<ReasoningDurationEvent>(extraBufferCapacity = 32)
    val reasoningDurationEvents: SharedFlow<ReasoningDurationEvent> = _reasoningDurationEvents.asSharedFlow()

    private val streamingAssistantStore = StreamingAssistantStore()
    val streamingAssistants: StateFlow<Map<String, StreamingAssistantMessage>> = streamingAssistantStore.messages

    fun acknowledgeRenderedAssistant(sessionId: String, messageId: String) {
        streamingAssistantStore.acknowledgeRenderedAssistant(sessionId, messageId)
    }

    @Volatile private var selectedLocalId: String? = null

    internal suspend fun bindSelectedThread(source: String, fork: Boolean): String {
        val id = requireNotNull(selectedLocalId) { "请先在工作区选中聊天会话" }
        val row = requireNotNull(sessionUseCase.getSessionById(id))
        val workspace = requireNotNull(resolveRunContext(row)).workspace
        val owner = CodexBackend.ThreadOwner(id, workspace.path, sessionModels.read(id).providerOverride)
        return codexBackend.bindThread(owner, source, fork) {
            selectedLocalId == id && !isSessionBusy(id) && sessionUseCase.getSessionById(id)?.workspacePath == workspace.path &&
                sessionModels.read(id).providerOverride == owner.provider
        }
    }

    fun setSelectedLocalSession(ownerToken: Any, sessionId: String?) {
        selectedLocalId = sessionId
        streamingAssistantStore.setSelectedSession(ownerToken, sessionId)
    }

    private val _retryStates = MutableStateFlow<Map<String, RetryState?>>(emptyMap())
    val retryStates: StateFlow<Map<String, RetryState?>> = _retryStates.asStateFlow()

    private val _requestQueueStates = MutableStateFlow<Map<String, RequestQueueState>>(emptyMap())
    val requestQueueStates: StateFlow<Map<String, RequestQueueState>> = _requestQueueStates.asStateFlow()

    private val _keySwitchStates = MutableStateFlow<Map<String, KeySwitchState?>>(emptyMap())
    val keySwitchStates: StateFlow<Map<String, KeySwitchState?>> = _keySwitchStates.asStateFlow()

    private val _queuedRequests = MutableStateFlow<Map<String, List<QueuedRequest>>>(emptyMap())
    val queuedRequests: StateFlow<Map<String, List<QueuedRequest>>> = _queuedRequests.asStateFlow()

    private val _runningCommandSessions = MutableStateFlow<Set<String>>(emptySet())
    val runningCommandSessions: StateFlow<Set<String>> = _runningCommandSessions.asStateFlow()

    /** UI 请求（切换会话/写草稿/删除会话）：运行器不持有 UI 状态，转发给聊天页处理。 */
    private val _uiRequests = MutableSharedFlow<AgentChatRequest>(extraBufferCapacity = 32)
    val uiRequests: SharedFlow<AgentChatRequest> = _uiRequests.asSharedFlow()

    fun started(sessionId: String) = agentRunStateStore.started(sessionId)

    fun isSessionRunning(sessionId: String): Boolean = sessionJobs[sessionId]?.isActive == true

    fun hasActiveSessions(sessionIds: Collection<String>): Boolean =
        sessionIds.any { sessionJobs[it]?.isActive == true }

    fun activeSessionIds(): Set<String> = sessionJobs.filterValues { it.isActive }.keys

    private fun findBackend(instanceId: String): ExecutionBackend? {
        executionBackendRegistry.backends.value.firstOrNull { it.instanceId == instanceId }?.let { return it }
        val current = executionBackendRegistry.currentBackend()
        if (current.instanceId == instanceId) return current
        return executionBackendRegistry.find(instanceId)
    }

    /**
     * 按会话已保存的 WorkspaceRef 固定运行上下文；legacy 会话只带路径时，只有该路径能在当前
     * 后端实例内确认为已知工作区才继续，否则判定失效。绝不在解析失败时回退到前台工作区。
     */
    private suspend fun resolveRunContext(session: ChatSessionEntity): RunContext? {
        val ref = session.workspaceRef
        if (ref != null) {
            val backend = findBackend(ref.backendInstanceId) ?: return null
            val workspace = workspaceRepository.resolveWorkspace(ref) ?: return null
            if (!isRunWorkspaceUsable(workspace, backend)) return null
            val bound = workspace.copy(backendId = backend.id, instanceId = backend.instanceId)
            return RunContext(backend, bound, browserTokenFor(bound))
        }
        // 只缺一个字段的“半截 ref”说明会话已有环境身份，不能降级成 legacy path。
        if (session.backendInstanceId != null || session.workspaceId != null) return null
        if (session.workspacePath.isBlank()) return null
        val backend = executionBackendRegistry.currentBackend()
        val workspace = workspaceRepository.resolveLegacyRunWorkspace(session.workspacePath) ?: return null
        if (!isRunWorkspaceUsable(workspace, backend)) return null
        val bound = workspace.copy(backendId = backend.id, instanceId = backend.instanceId)
        return RunContext(backend, bound, browserTokenFor(bound))
    }

    /** 插件后端不支持同一后端的并发工作区，运行必须仍停在前台选中的工作区。 */
    private fun isRunWorkspaceUsable(workspace: Workspace, backend: ExecutionBackend): Boolean {
        if (!workspace.available || workspace.instanceId != backend.instanceId) return false
        if (backend.id == ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID ||
            backend.id == ExecutionBackendRegistry.BUILTIN_REMOTE_SSH_ID
        ) return true
        return executionBackendRegistry.isWorkspaceCurrent(workspace.ref)
    }

    /**
     * 外部会话由插件显式传入工作区路径/ID。必须能解析到真实 Workspace（可用、路径一致）；
     * 解析不到时直接失效，不构造虚拟替工作区，避免宿主 fallback 工具跑到错误项目。
     */
    private fun resolveExternalRunContext(
        workspacePath: String,
        workspaceId: String?,
        backendId: String?
    ): RunContext? {
        val backend = if (backendId.isNullOrBlank()) {
            executionBackendRegistry.currentBackend()
        } else {
            findBackend(backendId) ?: return null
        }
        val path = workspacePath.trim()
        val ref = workspaceId?.takeIf { it.isNotBlank() }
            ?.let { WorkspaceRef(backend.instanceId, it) }
        val workspace = if (ref != null) {
            val resolved = workspaceRepository.resolveWorkspace(ref) ?: return null
            if (path.isNotEmpty() && resolved.path.trimEnd('/') != path.trimEnd('/')) return null
            if (!isRunWorkspaceUsable(resolved, backend)) return null
            resolved
        } else {
            val resolved = workspaceRepository.resolveLegacyWorkspace(path) ?: return null
            if (!isRunWorkspaceUsable(resolved, backend)) return null
            resolved
        }
        val bound = workspace.copy(backendId = backend.id, instanceId = backend.instanceId)
        return RunContext(backend, bound, browserTokenFor(bound))
    }

    internal val browserChatPreview get() = executionBackendRegistry.browserWorkspaceState.chatPreview

    private fun browserTokenFor(workspace: Workspace): BrowserWorkspaceToken? =
        workspaceRepository.bindBrowserWorkspace(workspace.ref)

    /** 运行上下文不可用：显式报错并清空该会话的排队请求，避免表单在错误项目里继续执行。 */
    private fun rejectRun(sessionId: String): Job {
        setAgentState(sessionId, AgentUIState.Error(context.getString(R.string.chat_workspace_unavailable)))
        _queuedRequests.update { it - sessionId }
        return Job().apply { complete() }
    }

    /** 进程启动时拉起订阅；重复调用幂等。 */
    fun start() {
        if (started) return
        started = true
        agentChatRequestBus.attach(chatRequestConsumerId)
        scope.launch {
            try {
                while (true) {
                    val request = agentChatRequestBus.receive()
                    try {
                        handleAgentChatRequest(request)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        FileLogger.w(TAG, "处理插件会话请求失败: $request", e)
                    }
                }
            } finally {
                agentChatRequestBus.detach(chatRequestConsumerId)
            }
        }

        scope.launch {
            terminalSessionProvider.tabFinishedEvents.collect { event ->
                val sessionId = event.sourceSessionId?.takeIf { it.isNotBlank() } ?: return@collect
                if (sessionUseCase.getSessionById(sessionId) == null) return@collect
                val result = "后台终端 ${event.title.ifBlank { event.tabId }} 已结束，退出码 ${event.exitCode}"
                messagePersistenceUseCase.persist(sessionId, MessageRole.TOOL, result,
                    toolName = "codex.exec", toolCallId = UUID.randomUUID().toString(), isContextExcluded = true)
                messagePersistenceUseCase.invalidateHistory(sessionId)
            }
        }

        scope.launch {
            keepaliveSettings.enabledFlow.collect { userKeepaliveEnabled = it }
        }

        scope.launch {
            approvalNotificationSettings.enabledFlow.collectLatest { enabled ->
                if (!enabled) agentApprovalNotificationManager.dismiss()
            }
        }

        scope.launch {
            combine(
                _agentStates,
                _runningTools,
                _preparingTools,
                _compactingSessions
            ) { states, tools, preparing, compacting ->
                states.filterValues { it is AgentUIState.Loading || it is AgentUIState.Streaming }
                    .keys
                    .associateWith { sid ->
                        val activeTool = tools[sid]?.values?.lastOrNull()?.takeIf { it.toolName.isNotBlank() }
                        val preparingName = preparing[sid]
                        when {
                            activeTool?.toolName == "codex.exec" -> "Codex 正在执行命令"
                            activeTool?.toolName == "codex.fileChange" -> "Codex 正在修改文件"
                            activeTool != null -> context.getString(
                                toolRunningLabelRes(activeTool.toolName, activeTool.toolArgs)
                            )
                            preparingName != null -> context.getString(toolRunningLabelRes(preparingName))
                            compacting[sid] == true -> context.getString(R.string.chat_compressing_context)
                            else -> context.getString(R.string.chat_status_thinking)
                        }
                    }
            }.combine(liveNotificationSettings.enabledFlow) { statuses, enabled ->
                if (enabled) statuses else emptyMap()
            }.distinctUntilChanged().debounce { if (it.isEmpty()) 0L else 350L }
                .collectLatest { statusMap ->
                    val running = statusMap.mapNotNull { (sid, label) ->
                        val session = sessionUseCase.getSessionById(sid) ?: return@mapNotNull null
                        if (session.parentId != null) return@mapNotNull null
                        AgentLiveNotificationManager.RunningSession(
                            sessionId = sid,
                            title = session.title.ifBlank { context.getString(R.string.chat_new_session_btn) },
                            statusLabel = label
                        )
                    }
                    agentLiveNotificationManager.update(running)
                }
        }
    }

    private fun setAgentState(sessionId: String, state: AgentUIState) {
        _agentStates.update { it + (sessionId to state) }
    }

    private fun setRunningTool(sessionId: String, msgId: String, tool: RunningToolOutput) {
        _runningTools.update { all ->
            all + (sessionId to ((all[sessionId] ?: emptyMap()) + (msgId to tool)))
        }
    }

    private fun removeRunningTool(sessionId: String, msgId: String) {
        _runningTools.update { all ->
            val sessionTools = all[sessionId] ?: return@update all
            val updated = sessionTools - msgId
            if (updated.isEmpty()) all - sessionId else all + (sessionId to updated)
        }
    }

    private fun setPreparingTool(sessionId: String, toolName: String?) {
        _preparingTools.update { current ->
            when {
                toolName == null -> if (current.containsKey(sessionId)) current - sessionId else current
                current[sessionId] != toolName -> current + (sessionId to toolName)
                else -> current
            }
        }
    }

    private fun setCompacting(sessionId: String, compacting: Boolean) {
        _compactingSessions.update { if (compacting) it + (sessionId to true) else it - sessionId }
    }

    private fun updateStreamingAssistant(
        sessionId: String,
        messageId: String,
        transform: (StreamingAssistantMessage) -> StreamingAssistantMessage
    ) {
        streamingAssistantStore.update(sessionId, messageId, transform)
    }

    private fun clearStreamingAssistant(sessionId: String, keepSettled: Boolean = false) {
        streamingAssistantStore.clear(sessionId, keepSettled)
    }

    private fun setRetryState(sessionId: String, state: RetryState?) {
        _retryStates.update { if (state == null) it - sessionId else it + (sessionId to state) }
    }

    private fun setRequestQueueState(sessionId: String, state: RequestQueueState?) {
        _requestQueueStates.update { if (state == null) it - sessionId else it + (sessionId to state) }
    }

    private fun setKeySwitchState(sessionId: String, state: KeySwitchState?) {
        _keySwitchStates.update { if (state == null) it - sessionId else it + (sessionId to state) }
    }

    private fun acquireKeepalive() {
        TerminalKeepaliveService.enablePersistent(context)
        if (!wakeLock.isHeld) {
            runCatching { wakeLock.acquire(KEEPALIVE_TIMEOUT_MS) }
                .onFailure { FileLogger.e(TAG, "acquire wakeLock failed", it) }
        }
        startWakeLockRenewal()
    }

    private fun releaseKeepalive() {
        wakeLockRenewJob?.cancel()
        wakeLockRenewJob = null
        if (wakeLock.isHeld) {
            runCatching { wakeLock.release() }
                .onFailure { FileLogger.e(TAG, "release wakeLock failed", it) }
        }
        if (!userKeepaliveEnabled && !terminalSessionManager.hasBackgroundTabs()) {
            TerminalKeepaliveService.disablePersistent(context)
        }
    }

    private fun startWakeLockRenewal() {
        if (wakeLockRenewJob?.isActive == true) return
        wakeLockRenewJob = scope.launch {
            while (isActive) {
                delay(KEEPALIVE_TIMEOUT_MS - WAKE_LOCK_RENEW_MARGIN_MS)
                if (activeSessionIds().isEmpty()) break
                runCatching { wakeLock.acquire(KEEPALIVE_TIMEOUT_MS) }
                    .onFailure { FileLogger.e(TAG, "renew wakeLock failed", it) }
            }
        }
    }

    private fun showAgentCompletedNotification(sessionId: String, userRequest: String) {
        val openAppIntent = MainActivity.sessionPendingIntent(context, sessionId)
        val notification = NotificationCompat.Builder(context, AGENT_COMPLETE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(context.getString(R.string.agent_complete_notification_title))
            .setContentText(agentCompleteNotificationBody(userRequest))
            .setContentIntent(openAppIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(sessionId, AGENT_COMPLETE_NOTIFICATION_ID, notification)
        }.onFailure { FileLogger.e(TAG, "发送 agent 完成通知失败", it) }
    }

    private fun agentCompleteNotificationBody(userRequest: String): String {
        if (userRequest.startsWith(BACKGROUND_NOTIFICATION_PREFIX)) {
            val titles = TASK_NOTIFICATION_TITLE_REGEX.findAll(userRequest)
                .map { it.groupValues[1] }
                .filter { it.isNotBlank() }
                .toList()
            return when {
                titles.isEmpty() -> context.getString(R.string.agent_complete_notification_body)
                titles.size == 1 -> context.getString(
                    R.string.agent_complete_notification_background_body, titles.first()
                )
                else -> context.getString(
                    R.string.agent_complete_notification_background_multi_body, titles.size
                )
            }
        }
        return userRequest.ifBlank { context.getString(R.string.agent_complete_notification_body) }
    }

    fun enqueueAgentRequest(
        request: String,
        modelRequest: String = request,
        currentFile: String? = null,
        selectedCode: String? = null,
        projectRoot: String = "",
        inputImages: List<AgentImage> = emptyList(),
        inputAttachments: List<AgentAttachment> = emptyList(),
        isAutoTrigger: Boolean = false,
        persistUserMessage: Boolean = true,
        targetSessionId: String? = null,
        teamTarget: String? = null
    ) {
        val sid = targetSessionId ?: return
        val started = executeAgentRequestStream(
            request = request,
            modelRequest = teamRequestText(modelRequest, teamTarget),
            currentFile = currentFile,
            selectedCode = selectedCode,
            projectRoot = projectRoot,
            inputImages = inputImages,
            inputAttachments = inputAttachments,
            targetSessionId = sid,
            isAutoTrigger = isAutoTrigger,
            persistUserMessage = persistUserMessage
        )
        if (started != null) return
        val req = QueuedRequest(
            id = UUID.randomUUID().toString(),
            teamTarget = teamTarget,
            request = request,
            modelRequest = modelRequest,
            currentFile = currentFile,
            selectedCode = selectedCode,
            projectRoot = projectRoot,
            inputImages = inputImages,
            inputAttachments = inputAttachments,
            isAutoTrigger = isAutoTrigger,
            persistUserMessage = persistUserMessage
        )
        _queuedRequests.update { all -> all + (sid to ((all[sid] ?: emptyList()) + req)) }
        if (teamTarget != null) interjectQueuedRequest(sid, req.id)
        // 入队期间阻塞方可能刚好结束并已走完消费队列的步骤，这里复查一次避免请求滞留。
        processNextInQueue(sid)
    }

    fun removeQueuedRequest(sessionId: String, id: String) = synchronized(sessionJobs) {
        _queuedRequests.update { all ->
            val queue = all[sessionId] ?: return@update all
            all + (sessionId to queue.filterNot { it.id == id && it.delivery != QueueDelivery.Inserting })
        }
    }

    fun moveQueuedRequest(sessionId: String, fromIndex: Int, toIndex: Int) {
        _queuedRequests.update { all ->
            val queue = all[sessionId] ?: return@update all
            if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) return@update all
            all + (sessionId to queue.toMutableList().apply { add(toIndex, removeAt(fromIndex)) })
        }
    }

    fun updateQueuedRequest(sessionId: String, id: String, newText: String, teamTarget: String? = null) = synchronized(sessionJobs) {
        val text = newText.trim()
        if (text.isEmpty()) return@synchronized
        _queuedRequests.update { all ->
            val queue = all[sessionId] ?: return@update all
            all + (
                sessionId to queue.map { req ->
                    if (req.id != id || req.delivery == QueueDelivery.Inserting) req
                    else req.edited(text, teamTarget)
                }
                )
        }
    }

    // 在任务登记时创建，允许 turn/start 返回前的点击；每轮独占，不能把插话交给下一轮。
    private val interjections = mutableMapOf<String, Channel<QueuedRequest>>()

    fun interjectQueuedRequest(sessionId: String, id: String) = synchronized(sessionJobs) {
        if (sessionId in rewindingSessions.value) return@synchronized
        val channel = interjections[sessionId]?.takeIf {
            sessionJobs[sessionId]?.isActive == true && sessionId !in _cancellingSessions.value
        }
        if (requestInterjection(_queuedRequests, sessionId, id, channel)) processNextInQueue(sessionId)
    }

    private fun finishInterjection(sessionId: String, request: QueuedRequest, state: QueueDelivery?) {
        _queuedRequests.update { all ->
            val queue = all[sessionId] ?: return@update all
            all + (sessionId to queue.mapNotNull {
                if (it !== request) it else state?.let { status -> request.copy(delivery = status) }
            })
        }
    }

    private fun processNextInQueue(sessionId: String) = synchronized(sessionJobs) {
        val next = _queuedRequests.value[sessionId]?.firstOrNull {
            it.delivery == QueueDelivery.Queued || it.delivery == QueueDelivery.NextTurn
        } ?: return@synchronized
        // 先准入再出队：会话仍被占用时请求留在队列里，由占用方结束时的 finally/finishCommand 继续消费。
        executeAgentRequestStream(
            request = next.request,
            modelRequest = next.outboundText(),
            currentFile = next.currentFile,
            selectedCode = next.selectedCode,
            projectRoot = next.projectRoot,
            inputImages = next.inputImages,
            inputAttachments = next.inputAttachments,
            targetSessionId = sessionId,
            isAutoTrigger = next.isAutoTrigger,
            persistUserMessage = next.persistUserMessage
        ) ?: return@synchronized
        _queuedRequests.update { all ->
            val queue = all[sessionId] ?: return@update all
            all + (sessionId to queue.filterNot { it.id == next.id })
        }
    }

    /** 命令执行结束后的接续：清理命令占用并按需启动后续动作或消费队列。 */
    fun onCommandFinished(sessionId: String) {
        finishCommand(sessionId, cancelled = false, followUp = null)
    }

    private fun startCommand(sessionId: String, job: Job): Boolean = synchronized(sessionJobs) {
        if (isSessionBusy(sessionId)) {
            job.cancel()
            return@synchronized false
        }
        _runningCommandSessions.update { it + sessionId }
        _rewindContextUsages.update { it - sessionId }
        streamingAssistantStore.setCommandRunning(sessionId, true)
        commandJobs[sessionId] = job
        trackLocalJob(sessionId, job)
        job.start()
        true
    }

    private fun finishCommand(sessionId: String, cancelled: Boolean, followUp: (() -> Unit)?, owner: Job? = null) {
        synchronized(sessionJobs) {
            if (owner != null && !commandJobs.remove(sessionId, owner)) return
            _runningCommandSessions.update { it - sessionId }
            streamingAssistantStore.setCommandRunning(sessionId, false)
            if (cancelled || sessionId in rewindingSessions.value) return
            if (followUp != null) {
                followUp()
                return
            }
        }
        processNextInQueue(sessionId)
    }

    suspend fun withSessionRewind(sessionId: String, idleOnly: Boolean = false, rewind: suspend () -> Unit): Boolean {
        val session = sessionUseCase.getSessionById(sessionId) ?: return false
        val runContext = resolveRunContext(session) ?: return false
        val jobs = synchronized(sessionJobs) {
            if (sessionId in rewindingSessions.value) return false
            if (idleOnly && (isSessionRunning(sessionId) || !_queuedRequests.value[sessionId].isNullOrEmpty() ||
                    localJobs[sessionId].orEmpty().any { it.isActive })) return false
            rewindingSessions.update { it + sessionId }
            _queuedRequests.update { it - sessionId }
            localJobs[sessionId].orEmpty().toList()
        }
        try {
            jobs.forEach { it.cancel() }
            withContext(NonCancellable) { jobs.forEach { it.join() } }
            synchronized(sessionJobs) {
                sessionJobs.remove(sessionId)
                commandJobs.remove(sessionId)
                _runningCommandSessions.update { it - sessionId }
                streamingAssistantStore.clearSession(sessionId)
                setAgentState(sessionId, AgentUIState.Idle)
                _runningTools.update { it - sessionId }
                setCompacting(sessionId, false)
                clearContextUsage(sessionId)
                _compactionFailedSessions.update { it - sessionId }
                setRetryState(sessionId, null)
            }
            currentCoroutineContext().ensureActive()
            return withContext(BackendExecutionContext.bind(runContext.backend, runContext.workspace)) {
                BackendExecutionContext.binding()?.checkActive(executionBackendRegistry)
                rewind()
                true
            }
        } finally {
            synchronized(sessionJobs) { rewindingSessions.update { it - sessionId } }
                processNextInQueue(sessionId)
        }
    }

    /** /compress：手动压缩当前会话上下文；结束后续跑队列。 */
    fun stopAgentSession(sessionId: String) {
        if (sessionId in rewindingSessions.value) return
        val job = sessionJobs[sessionId] ?: return
        if (!job.isActive) return
        val isExternal = sessionId in externalSessionIds
        val runningTools = _runningTools.value[sessionId]?.values?.toList() ?: emptyList()
        val stoppedText = context.getString(R.string.agent_stopped_by_user)
        FileLogger.d(
            TAG,
            "stopAgent: sid=$sessionId runningTools=${runningTools.size} state=${_agentStates.value[sessionId]}"
        )
        val stoppedAssistant = streamingAssistantStore.settlePartial(
            sessionId = sessionId,
            stoppedText = stoppedText,
            stoppedAt = System.currentTimeMillis(),
            hasRunningTools = runningTools.isNotEmpty()
        )
        stoppedAssistant?.reasoningStartMs?.let { start ->
            stoppedAssistant.reasoningEndMs?.minus(start)?.takeIf { it > 0 }?.let { duration ->
                _reasoningDurationEvents.tryEmit(ReasoningDurationEvent(stoppedAssistant.messageId, duration))
            }
        }
        val settlement = if (isExternal) null else scope.launch(start = CoroutineStart.LAZY) {
            if (runningTools.isNotEmpty()) {
                runningTools.forEach { running ->
                    val partial = running.text.trimEnd()
                    val content = if (partial.isNotEmpty()) "$partial\n\n$stoppedText" else stoppedText
                    messagePersistenceUseCase.persist(
                        sessionId = sessionId,
                        role = MessageRole.TOOL,
                        content = content,
                        id = running.messageId,
                        toolCallId = running.messageId.removePrefix("tool_"),
                        toolName = running.toolName.ifBlank { null },
                        toolArgs = running.toolArgs,
                        isError = true
                    )
                }
            } else if (stoppedAssistant != null) {
                messagePersistenceUseCase.persist(
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    content = stoppedAssistant.content,
                    id = stoppedAssistant.messageId,
                    reasoning = stoppedAssistant.reasoning.ifEmpty { null },
                    isError = true, isContextExcluded = true
                )
                streamingAssistantStore.markPersisted(
                    sessionId, stoppedAssistant.messageId, stoppedAssistant.content, stoppedAssistant.reasoning
                )
            }
        }
        synchronized(sessionJobs) {
            if (sessionId in rewindingSessions.value || sessionJobs[sessionId] !== job) {
                settlement?.cancel()
                return
            }
            if (settlement != null) trackLocalJob(sessionId, settlement)
            // 先登记「取消中」再取消 job：job 结束回调里会把它清掉，顺序反了会漏掉这段真空期。
            _cancellingSessions.update { it + sessionId }
            setAgentState(sessionId, AgentUIState.Idle)
            _runningTools.update { it - sessionId }
            setPreparingTool(sessionId, null)
            setCompacting(sessionId, false)
            setRetryState(sessionId, null)
            setKeySwitchState(sessionId, null)
            settlement?.start()
            job.cancel()
        }
    }

    fun resetGoalEmptyTurns(sessionId: String) {
        goalEmptyTurnCounts.remove(sessionId)
    }

    fun clearContextUsage(sessionId: String) = synchronized(sessionJobs) {
        _rewindContextUsages.update { it - sessionId }
    }

    suspend fun stopAllAgentsAndJoin() {
        val jobs = (sessionJobs.values + commandJobs.values).distinct()
        stopAllAgents()
        jobs.forEach { it.join() }
        while (sessionJobs.isNotEmpty() || commandJobs.isNotEmpty()) {
            (sessionJobs.values + commandJobs.values).distinct().forEach { it.join() }
        }
    }

    fun stopAllAgents() {
        val jobs = sessionJobs.values.filter { it.isActive }
        _queuedRequests.value = emptyMap()
        goalEmptyTurnCounts.clear()
        _subAgentCards.value.keys.forEach { id ->
            markSubAgentFinished(id, SubAgentCardStatus.STOPPED)
        }
        jobs.forEach { it.cancel() }
        sessionJobs.clear()
        _cancellingSessions.value = emptySet()
        externalSessionIds.clear()
        commandJobs.values.forEach { it.cancel() }
        commandJobs.clear()
        _runningCommandSessions.value = emptySet()
        _agentStates.update { states -> states.mapValues { AgentUIState.Idle } }
        streamingAssistantStore.clearAll()
        _runningTools.value = emptyMap()
        _retryStates.value = emptyMap()
        releaseKeepalive()
    }

    private val sessionModels = SessionModelStore(context)

    fun clearSessionRuntimeState(sessionId: String) {
        memberActions.forget(sessionId)
        sessionModels.save(sessionId, null)
        clearContextUsage(sessionId)
        streamingAssistantStore.clearSession(sessionId)
        _queuedRequests.update { it - sessionId }
        sessionJobs[sessionId]?.cancel()
        sessionJobs.remove(sessionId)
        externalSessionIds.remove(sessionId)
        commandJobs[sessionId]?.cancel()
        commandJobs.remove(sessionId)
        _runningCommandSessions.update { it - sessionId }
        _agentStates.update { it - sessionId }
        _runningTools.update { it - sessionId }
        _retryStates.update { it - sessionId }
        _cancellingSessions.update { it - sessionId }
    }

    private fun markSubAgentRunning(subSessionId: String) {
        scope.launch {
            val session = runCatching { sessionUseCase.getSessionById(subSessionId) }.getOrNull()
            val card = SubAgentCardState(
                subSessionId = subSessionId,
                agentName = session?.subagentType?.takeIf { it.isNotBlank() && it != "subagent" },
                title = session?.title.orEmpty(),
                status = SubAgentCardStatus.RUNNING,
                startedAt = System.currentTimeMillis()
            )
            _subAgentCards.update { it + (subSessionId to card) }
        }
    }

    private fun markSubAgentFinished(
        subSessionId: String,
        status: SubAgentCardStatus
    ) {
        _subAgentCards.update { cards ->
            val previous = cards[subSessionId]
            val startedAt = previous?.startedAt ?: System.currentTimeMillis()
            val updated = cards + (
                subSessionId to SubAgentCardState(
                    subSessionId = subSessionId,
                    agentName = previous?.agentName,
                    title = previous?.title.orEmpty(),
                    status = status,
                    excerpt = previous?.excerpt,
                    changedFiles = previous?.changedFiles.orEmpty(),
                    elapsedMs = System.currentTimeMillis() - startedAt,
                    startedAt = startedAt
                )
                )
            if (updated.size > MAX_SUBAGENT_CARDS) {
                updated.entries.sortedByDescending { it.value.startedAt }
                    .take(MAX_SUBAGENT_CARDS).associate { it.key to it.value }
            } else {
                updated
            }
        }
    }

    private suspend fun handleAgentChatRequest(request: AgentChatRequest) {
        when (request) {
            is AgentChatRequest.Send -> {
                if (sessionUseCase.getSessionById(request.sessionId) == null) return
                enqueueAgentRequest(
                    request = request.text,
                    projectRoot = request.workspacePath,
                    targetSessionId = request.sessionId
                )
            }
            is AgentChatRequest.Stop -> stopAgentSession(request.sessionId)
            is AgentChatRequest.Select,
            is AgentChatRequest.SetDraft,
            is AgentChatRequest.Delete -> _uiRequests.tryEmit(request)
        }
    }

    private suspend fun recordCodexUsage(
        sessionId: String,
        codex: CodexSession,
        turnId: String,
        status: String,
        startedAt: Long
    ) {
        val usage = codex.takeUsage(turnId) ?: return
        fun Long.asCount() = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        try {
            llmCallRecordDao.insert(
                LlmCallRecordEntity(
                    sessionId = sessionId,
                    model = codex.resolvedModel,
                    reasoningEffort = codex.effort,
                    inputTokens = usage.inputTokens.asCount(),
                    outputTokens = usage.outputTokens.asCount(),
                    cachedInputTokens = usage.cachedInputTokens.asCount(),
                    cacheCreationTokens = usage.cacheWriteInputTokens.asCount(),
                    status = status,
                    createdAt = startedAt
                )
            )
        } catch (e: Exception) {
            FileLogger.w(TAG, "Codex usage insert failed: ${e.javaClass.simpleName}")
        }
    }

    private fun launchCodexTurn(
        request: String,
        modelRequest: String,
        attachments: List<AgentAttachment>,
        projectRoot: String,
        sessionId: String,
        persistUserMessage: Boolean,
        isAutoTrigger: Boolean,
        inputImages: List<AgentImage> = emptyList()
    ): Job? {
        val inbox = Channel<QueuedRequest>(Channel.UNLIMITED)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            rewindSnapshots.remove(sessionId)
            fileSnapshots.remove(sessionId)
            val userMsgId = UUID.randomUUID().toString()
            var aiLogSequence = 0
            var openedSession: CodexSession? = null
            try {
                sessionUseCase.beginRunRecovery(sessionId, userMsgId)
                if (persistUserMessage && !isAutoTrigger) {
                    messagePersistenceUseCase.persist(sessionId, MessageRole.USER, request, id = userMsgId, attachments = attachments)
                    messagePersistenceUseCase.invalidateHistory(sessionId)
                    sessionUseCase.touch(sessionId, messagePersistenceUseCase.nextTimestamp())
                }
                setAgentState(sessionId, AgentUIState.Streaming)
                val session = checkNotNull(sessionUseCase.getSessionById(sessionId)) { context.getString(R.string.chat_workspace_unavailable) }
                val team = session.workflowId == TEAM_WORKFLOW
                val runContext = checkNotNull(resolveRunContext(session)) { context.getString(R.string.chat_workspace_unavailable) }
                val cwd = runContext.workspacePath
                check(runContext.backend.id == ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID &&
                    cwd.isNotBlank() && session.workspacePath == cwd && (projectRoot.isBlank() || projectRoot == cwd) &&
                    withContext(Dispatchers.IO) { java.io.File(cwd).isDirectory }
                ) { context.getString(R.string.chat_workspace_unavailable) }
                val permissionProject = permissionRulesRepository.captureProject(cwd)
                val browserToken = runContext.browserToken
                val artifactWorkspace = workspaceRepository.activeWorkspace()?.takeIf {
                    it.available && it.ref == runContext.workspace.ref && it.path == cwd
                }
                val includesFiles = attachments.isNotEmpty() || inputImages.isNotEmpty()
                suspend fun checkAttachments(files: List<AgentAttachment> = attachments, images: List<AgentImage> = inputImages) {
                    if (files.isEmpty() && images.isEmpty()) return
                    check(artifactWorkspace != null && workspaceRepository.activeWorkspace() == artifactWorkspace) {
                        "附件所在的工作区已切换，请切回原工作区后重新发送。"
                    }
                    withContext(Dispatchers.IO) { validateCodexUploads(files, images, cwd) }
                }
                // CLI 在首轮开始后才持久化 rollout；先排除无效附件，启动后再复核。
                checkAttachments()
                val pluginTools = try {
                    codexPlugins.get().tools()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                val selection = sessionModels.read(sessionId)
                val rootEnabled = rootAccessManager.isEnabled()
                val rootExecutionMode = rootAccessManager.executionMode()
                val recent = agentMessageDao.getMessagesPageDescending(sessionId, null, null, 40)
                    .filter { it.id != userMsgId && !it.isError && !it.isContextExcluded && !it.isCompacted &&
                        (it.role == MessageRole.USER.name || it.role == MessageRole.ASSISTANT.name) && it.content.isNotBlank() }
                    .let { rows ->
                        if (!persistUserMessage && rows.firstOrNull()?.let {
                                it.role == MessageRole.USER.name && it.content == request
                            } == true) rows.drop(1) else rows
                    }.take(12).asReversed()
                val codex = codexBackend.open(
                    historyFallback = recent.joinToString("\n") { "${it.role}: ${it.content.take(2000)}" }.ifBlank { null },
                    baseInstructions = context.getSharedPreferences("codex_prompts", Context.MODE_PRIVATE)
                        .getString("baseInstructions", null),
                    pluginTools = pluginTools,
                    sessionId = sessionId,
                    projectPath = cwd,
                    cwd = "/root/workspace",
                    model = (selection?.model ?: agentEngineSettings.model()).ifBlank { null },
                    effort = (selection?.effort ?: agentEngineSettings.effort()).ifBlank { null },
                    providerOverride = selection.providerOverride,
                    rootEnabled = rootEnabled,
                    autoReview = CodexPermissionRules.useAutoReview(
                        agentEngineSettings.autoApprove(), permissionRulesRepository.loadEffectiveForProject(permissionProject)
                    ),
                    team = team,
                    subagentMaxRunning = generalSettingsRepository.subagentMaxRunning(),
                    compactPercent = generalSettingsRepository.compactionThresholdPercent(),
                    goalTokens = generalSettingsRepository.goalMaxTokens(),
                    networkRetries = generalSettingsRepository.maxNetworkRetries().coerceIn(0, 100)
                )
                openedSession = codex
                val reply = CodexTurnReply()
                val refresh = CodexStreamRefresh()
                val reasoning = CodexSummary()
                val childProgress = CodexChildProgress()
                val assistantId = UUID.randomUUID().toString()
                var streamId = assistantId
                var savedSummary = ""
                val eventLock = Mutex()
                var persistedToolMessage = false
                val activeTools = ConcurrentHashMap<String, CodexToolState>()
                val snapshot = CodexRewind(userMsgId, cwd)
                val perFile = FileRewinds(userMsgId, cwd)
                val done = CompletableDeferred<CodexEvent>()
                val expectedTurn = CompletableDeferred<String>()

                fun itemIdOf(item: JsonObject): String =
                    (item["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: UUID.randomUUID().toString()

                fun routedItemId(threadId: String, itemId: String) =
                    if (threadId == codex.threadId) itemId else "child_${threadId}_$itemId"

                val reports = TeamReportIds(assistantId)
                suspend fun publishChild(child: CodexChildProgress.Update) {
                    val id = reports.id(child.threadId, child.turnId)
                    messagePersistenceUseCase.persist(sessionId, MessageRole.TOOL, child.body,
                        id = id, toolCallId = id, toolName = "codex.agents",
                        isError = child.failed, isContextExcluded = true)
                    persistedToolMessage = true
                }

                suspend fun persistMemberLogs(entries: List<Pair<String, CodexTeamLog>>) {
                    for ((key, entry) in entries) {
                        val report = reports.id(entry.threadId, entry.turnId)
                        messagePersistenceUseCase.persist(sessionId, MessageRole.TOOL,
                            Json.encodeToString(entry.copy(reportId = report)), id = "${assistantId}_team_$key",
                            toolName = if (entry.kind in setOf("question", "answer")) "codex.team.exchange" else "codex.team.log",
                            toolArgs = entry.threadId, isContextExcluded = true)
                    }
                }

                suspend fun finishMembers() = withContext(NonCancellable) {
                    val snapshots = childProgress.finish()
                    if (team) persistMemberLogs(childProgress.drainLogs())
                    snapshots.forEach { publishChild(it) }
                }

                fun itemTypeOf(item: JsonObject): String =
                    (item["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()

                fun strOf(item: JsonObject, key: String): String =
                    (item[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

                fun itemFailed(item: JsonObject): Boolean {
                    val status = strOf(item, "status").lowercase()
                    return status in setOf("failed", "error", "cancelled", "canceled", "rejected", "declined", "interrupted") ||
                        (item["isError"] as? JsonPrimitive)?.contentOrNull == "true" ||
                        (item["success"] as? JsonPrimitive)?.contentOrNull == "false"
                }

                fun itemSucceeded(item: JsonObject) = !itemFailed(item) &&
                    (strOf(item, "status").equals("completed", ignoreCase = true) ||
                        (item["success"] as? JsonPrimitive)?.contentOrNull == "true")

                val generatedPaths = linkedSetOf<String>()
                var commandSucceeded = false
                var attemptedFileWork = false
                val generatedFiles = artifactWorkspace?.let { withContext(Dispatchers.IO) { CodexGeneratedFiles(cwd) } }

                fun commandArgs(
                    command: String,
                    threadId: String? = codex.threadId,
                    item: JsonObject? = null,
                    previous: String? = null
                ): String {
                    val old = previous?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                    return buildJsonObject {
                        put("command", command.ifBlank { old?.let { strOf(it, "command") }.orEmpty() })
                        put("sessionId", sessionId)
                        put("parentThreadId", codex.threadId.orEmpty())
                        (item?.let { strOf(it, "id") } ?: old?.let { strOf(it, "itemId") })?.let { put("itemId", it) }
                        threadId?.takeIf { it.isNotBlank() }?.let { put("threadId", it) }
                        val processId = item?.get("processId") as? JsonPrimitive
                            ?: item?.get("process_id") as? JsonPrimitive
                            ?: old?.get("processId") as? JsonPrimitive
                        processId?.contentOrNull?.takeIf { it.isNotBlank() }?.let { put("processId", it) }
                    }.toString()
                }

                fun changePaths(changes: JsonElement?): List<String> = when (changes) {
                    is JsonArray -> changes.mapNotNull { el ->
                        val obj = el as? JsonObject ?: return@mapNotNull null
                        (obj["path"] as? JsonPrimitive)?.contentOrNull
                            ?: (obj["file"] as? JsonPrimitive)?.contentOrNull
                            ?: (obj["filename"] as? JsonPrimitive)?.contentOrNull
                    }
                    is JsonObject -> changes.keys.toList()
                    else -> emptyList()
                }

                fun fileChangeArgs(paths: List<String>): String = buildJsonObject {
                    if (paths.isNotEmpty()) put("path", paths.first())
                    if (paths.size > 1) put("paths", paths.joinToString(", "))
                }.toString()

                fun describeFileChanges(changes: JsonElement?): String {
                    val lines = mutableListOf<String>()
                    fun add(path: String, kind: String, diff: String?) {
                        val label = kind.ifBlank { "update" }
                        if (path.isNotBlank()) lines.add("$label $path") else if (!diff.isNullOrBlank()) lines.add(label)
                        if (!diff.isNullOrBlank()) lines.add(diff.trimEnd())
                    }
                    when (changes) {
                        is JsonArray -> changes.forEach { el ->
                            val obj = el as? JsonObject ?: return@forEach
                            val path = (obj["path"] as? JsonPrimitive)?.contentOrNull
                                ?: (obj["file"] as? JsonPrimitive)?.contentOrNull
                                ?: (obj["filename"] as? JsonPrimitive)?.contentOrNull
                                ?: ""
                            val kind = (obj["kind"] as? JsonPrimitive)?.contentOrNull
                                ?: (obj["type"] as? JsonPrimitive)?.contentOrNull
                                ?: ""
                            val diff = (obj["diff"] as? JsonPrimitive)?.contentOrNull
                            add(path, kind, diff)
                        }
                        is JsonObject -> changes.forEach { (path, value) ->
                            val obj = value as? JsonObject
                            val kind = (obj?.get("kind") as? JsonPrimitive)?.contentOrNull
                                ?: (obj?.get("type") as? JsonPrimitive)?.contentOrNull
                                ?: ""
                            val diff = (obj?.get("diff") as? JsonPrimitive)?.contentOrNull
                            add(path, kind, diff)
                        }
                        else -> Unit
                    }
                    return lines.joinToString("\n")
                }

                val planDraft = StringBuilder()
                var savedPlan = ""
                fun draftText() = reply.toString() + planDraft.toString().removePrefix(savedPlan)
                fun refreshAssistant(force: Boolean = false) {
                    if (!refresh.ready(System.nanoTime() / 1_000_000L, reply.length + planDraft.length, force)) return
                    val summary = reasoning.toString().removePrefix(savedSummary)
                    val content = draftText()
                    if (summary.isBlank() && content.isEmpty()) return
                    updateStreamingAssistant(sessionId, streamId) {
                        it.copy(content = content, reasoning = summary, isProgress = reply.isProgress)
                    }
                }

                suspend fun startToolItem(item: JsonObject, toolName: String, toolArgs: String, itemId: String = itemIdOf(item)) {
                    if (activeTools.containsKey(itemId)) return
                    val msgId = "tool_$itemId"
                    activeTools[itemId] = CodexToolState(itemId, msgId, toolName, toolArgs)
                    messagePersistenceUseCase.persist(
                        sessionId,
                        MessageRole.TOOL,
                        "${SessionUseCase.PENDING_TOOL_MARKER} $toolName",
                        id = msgId,
                        toolCallId = itemId,
                        toolName = toolName,
                        toolArgs = toolArgs,
                        isError = false
                    )
                    setRunningTool(sessionId, msgId, RunningToolOutput(msgId, "", toolName, toolArgs))
                    persistedToolMessage = true
                }

                suspend fun finalizeActiveTools() {
                    val leftovers = activeTools.values.toList()
                    activeTools.clear()
                    leftovers.forEach { state ->
                        val output = state.result().ifBlank { "Codex 在返回工具结果前结束了本轮。请先核对操作状态。" }
                        messagePersistenceUseCase.persist(
                            sessionId,
                            MessageRole.TOOL,
                            output,
                            id = state.msgId,
                            toolCallId = state.itemId,
                            toolName = state.toolName,
                            toolArgs = state.toolArgs,
                            isError = true
                        )
                        removeRunningTool(sessionId, state.msgId)
                    }
                }

                suspend fun progress(name: String, body: String, key: String = name) {
                    val id = "${assistantId}_$key"
                    messagePersistenceUseCase.persist(sessionId, MessageRole.TOOL, body,
                        id = id, toolCallId = id, toolName = name, isContextExcluded = true)
                    if (name != "codex.commentary") persistedToolMessage = true
                }

                suspend fun saveCommentary(itemId: String, beforeTool: Boolean = false) {
                    val update = reply.takeProgress(beforeTool) ?: return
                    progress("codex.commentary", update, "commentary_$itemId")
                    updateStreamingAssistant(sessionId, streamId) { it.copy(content = "", isProgress = false) }
                }

                val pendingDiffs = mutableMapOf<String, String>()
                var lastDiffAt: Long? = null
                suspend fun flushDiffs(force: Boolean) {
                    val now = System.nanoTime() / 1_000_000L
                    val previous = lastDiffAt
                    if (!force && previous != null && now - previous < 500L) return
                    for ((key, body) in pendingDiffs) progress("codex.diff", body, key)
                    pendingDiffs.clear()
                    lastDiffAt = now
                }
                val lastProgress = java.util.concurrent.atomic.AtomicLong(System.nanoTime())
                val pendingApprovals = java.util.concurrent.atomic.AtomicInteger(0)
                val sandboxFailures = CodexSandboxFailures()
                fun dispatchTool(requestId: String, operation: Job) {
                    pendingApprovals.incrementAndGet()
                    operation.invokeOnCompletion {
                        lastProgress.set(System.nanoTime())
                        pendingApprovals.decrementAndGet()
                        if (it != null) codex.respondToolFailure(requestId, "工具调用已取消")
                    }
                    if (codex.bindToolRequest(requestId, operation)) operation.start() else operation.cancel()
                }
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    fun eventThreadId(event: CodexEvent): String? = when (event) {
                        is CodexEvent.ThreadStarted -> event.threadId
                        is CodexEvent.TurnStarted -> event.threadId
                        is CodexEvent.AgentMessageDelta -> event.threadId
                        is CodexEvent.ReasoningDelta -> event.threadId
                        is CodexEvent.CommandOutputDelta -> event.threadId
                        is CodexEvent.ItemStarted -> event.threadId
                        is CodexEvent.ItemCompleted -> event.threadId
                        is CodexEvent.TurnCompleted -> event.threadId
                        is CodexEvent.TokenUsageUpdated -> event.threadId
                        is CodexEvent.TurnFailed -> event.threadId
                        is CodexEvent.Progress -> event.threadId
                        is CodexEvent.BrowserCall -> event.threadId
                        is CodexEvent.RootCall -> event.threadId
                        is CodexEvent.WorkspaceRead -> event.threadId
                        is CodexEvent.PluginCall -> event.threadId
                        is CodexEvent.McpCall -> event.threadId
                        else -> null
                    }
                    fun eventTurnId(event: CodexEvent): String? = when (event) {
                        is CodexEvent.TurnStarted -> event.turnId
                        is CodexEvent.AgentMessageDelta -> event.turnId
                        is CodexEvent.ReasoningDelta -> event.turnId
                        is CodexEvent.CommandOutputDelta -> event.turnId
                        is CodexEvent.ItemStarted -> event.turnId
                        is CodexEvent.ItemCompleted -> event.turnId
                        is CodexEvent.TurnCompleted -> event.turnId
                        is CodexEvent.TokenUsageUpdated -> event.turnId
                        is CodexEvent.TurnFailed -> event.turnId
                        is CodexEvent.BrowserCall -> event.turnId
                        is CodexEvent.RootCall -> event.turnId
                        is CodexEvent.WorkspaceRead -> event.turnId
                        is CodexEvent.PluginCall -> event.turnId
                        is CodexEvent.McpCall -> event.turnId
                        is CodexEvent.Progress -> (event.params["turnId"] as? JsonPrimitive)?.contentOrNull
                        is CodexEvent.ApprovalRequested -> (event.request.params["turnId"] as? JsonPrimitive)?.contentOrNull
                        else -> null
                    }
                    collectCodexEvents(codex.events(), done, eventLock) eventHandler@{ ev ->
                        val eventThreadId = eventThreadId(ev)
                        val eventTurnId = eventTurnId(ev)
                        if (eventThreadId == codex.threadId && !eventTurnId.isNullOrBlank() && eventTurnId != expectedTurn.await()) {
                            when (ev) {
                                is CodexEvent.WorkspaceRead -> codex.respondToolFailure(ev.requestId, "Turn ended")
                                is CodexEvent.BrowserCall -> codex.respondBrowser(ev.requestId, false, "回合已结束", null)
                                is CodexEvent.RootCall -> codex.respondRoot(ev.requestId, false, "调用所属回合已结束")
                                is CodexEvent.PluginCall -> codex.respondPlugin(ev.requestId, false, "回合已结束", null)
                                is CodexEvent.McpCall -> codex.respondMcp(ev.requestId, CodexMcpBridge.failure().response)
                                else -> Unit
                            }
                            return@eventHandler
                        }
                        lastProgress.set(System.nanoTime())
                        codex.threadId?.let { parent ->
                            val update = childProgress.observe(ev, parent)
                            val retired = childProgress.takeRetired()
                            val logs = if (team) childProgress.log(ev, parent) else emptyList()
                            if (update != null || retired != null || logs.isNotEmpty()) withContext(NonCancellable) {
                                persistMemberLogs(logs)
                                if (retired != null) publishChild(retired)
                                if (update != null) publishChild(update)
                            }
                        }
                        if (team && eventThreadId != codex.threadId) {
                            when (ev) {
                                is CodexEvent.Progress, is CodexEvent.ItemStarted, is CodexEvent.CommandOutputDelta -> return@eventHandler
                                is CodexEvent.ItemCompleted -> {
                                    if (itemTypeOf(ev.item) == "commandExecution" && (itemFailed(ev.item) ||
                                            (strOf(ev.item, "exitCode").toIntOrNull() ?: 0) != 0)) {
                                        sandboxFailures.record(ev, strOf(ev.item, "aggregatedOutput").ifBlank { strOf(ev.item, "output") })
                                    }
                                    if (itemTypeOf(ev.item) == "fileChange" && itemSucceeded(ev.item)) {
                                        generatedPaths.addAll(changePaths(ev.item["changes"]))
                                    }
                                    return@eventHandler
                                }
                                else -> Unit
                            }
                        }
                        when (ev) {
                            is CodexEvent.Progress -> {
                                val p = ev.params
                                val turn = (p["turnId"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                                if (ev.threadId != codex.threadId && ev.method in setOf("item/plan/delta", "turn/plan/updated",
                                        "thread/goal/cleared", "thread/goal/updated", "model/rerouted")) return@eventHandler
                                when (ev.method) {
                                    "item/commandExecution/terminalInteraction" -> {
                                        val itemId = strOf(p, "itemId")
                                        val processId = strOf(p, "processId")
                                        val routedId = routedItemId(ev.threadId, itemId)
                                        val state = activeTools[routedId]
                                        if (state?.toolName == "codex.exec" && processId.isNotBlank() && codex.ownsTurn(ev.threadId, turn)) {
                                            val args = runCatching { Json.parseToJsonElement(state.toolArgs).jsonObject }.getOrDefault(JsonObject(emptyMap()))
                                            val enriched = buildJsonObject {
                                                args.forEach { (key, value) -> put(key, value) }
                                                put("threadId", ev.threadId)
                                                put("processId", processId)
                                            }.toString()
                                            state.toolArgs = enriched
                                            setRunningTool(sessionId, state.msgId, state.preview())
                                        }
                                    }
                                    "hook/started", "hook/completed" -> hookProgress(p)?.let { (id, body) ->
                                        progress("codex.hook", body, "hook_$id")
                                    }
                                    "turn/plan/updated" -> codexPlan(p)?.let { progress("todo", it) }
                                    "turn/diff/updated" -> {
                                        val diff = strOf(p, "diff")
                                        if (diff.isNotBlank()) {
                                            pendingDiffs["diff_${ev.threadId}"] = diff
                                            flushDiffs(force = false)
                                        }
                                    }
                                    "item/fileChange/outputDelta" -> {
                                        val state = activeTools[routedItemId(ev.threadId, strOf(p, "itemId"))]
                                        if (state != null && state.append(strOf(p, "delta"))) {
                                            setRunningTool(sessionId, state.msgId, state.preview())
                                        }
                                    }
                                    "item/fileChange/patchUpdated" -> {
                                        val patch = (p["changes"] as? JsonArray).orEmpty().mapNotNull { value ->
                                            val change = value as? JsonObject ?: return@mapNotNull null
                                            val path = strOf(change, "path")
                                            val diff = strOf(change, "diff")
                                            if (diff.isBlank()) null else "--- a/$path\n+++ b/$path\n$diff"
                                        }.joinToString("\n")
                                        if (patch.isNotBlank()) {
                                            pendingDiffs["patch_${routedItemId(ev.threadId, strOf(p, "id"))}"] = patch
                                            flushDiffs(force = false)
                                        }
                                    }
                                    "item/plan/delta" -> {
                                        planDraft.append(strOf(p, "delta"))
                                        refreshAssistant()
                                    }
                                    "model/rerouted" -> progress("codex.model",
                                        "模型已切换 ${strOf(p, "fromModel")} → ${strOf(p, "toModel")} · ${strOf(p, "reason")}")
                                    "thread/goal/cleared" -> progress("codex.goal", "目标已清除")
                                    "thread/goal/updated" -> (p["goal"] as? JsonObject)?.let {
                                        progress("codex.goal", strOf(it, "objective") + " · " + strOf(it, "status"))
                                    }
                                    "item/mcpToolCall/progress" -> {
                                        val rawId = strOf(p, "itemId")
                                        val routedId = routedItemId(ev.threadId, rawId)
                                        val state = activeTools[routedId] ?: run {
                                            val item = buildJsonObject {
                                                put("id", rawId)
                                                put("type", "mcpToolCall")
                                                put("server", strOf(p, "server"))
                                                put("tool", strOf(p, "tool"))
                                                p["arguments"]?.let { put("arguments", it) }
                                            }
                                            val display = mcpDisplay(item)
                                            startToolItem(item, display.name, display.args, routedId)
                                            activeTools[routedId]
                                        }
                                        val update = mcpProgressText(p)
                                        if (state != null && update.isNotBlank() && state.append("$update\n")) {
                                            setRunningTool(sessionId, state.msgId, state.preview())
                                        }
                                    }
                                    else -> if (ev.method.contains("mcp", ignoreCase = true)) {
                                        val safe = mcpProgressText(p)
                                        if (safe.isNotBlank()) progress("mcp", safe, "mcp_${ev.method}_${strOf(p, "itemId")}")
                                    }
                                }
                            }
                            is CodexEvent.AgentMessageDelta -> {
                                if (ev.threadId == codex.threadId) {
                                    reply.append(ev.itemId, ev.delta)
                                    refreshAssistant(force = reply.length == ev.delta.length)
                                }
                            }
                            is CodexEvent.ReasoningDelta -> {
                                if (ev.threadId == codex.threadId) {
                                    reasoning.append(ev)
                                    if (ev.delta.isNotEmpty()) {
                                        val now = System.currentTimeMillis()
                                        updateStreamingAssistant(sessionId, streamId) {
                                            if (it.reasoningStartMs == null || it.reasoningEndMs != null) {
                                                it.copy(reasoningStartMs = it.reasoningStartMs ?: now, reasoningEndMs = null)
                                            } else it
                                        }
                                        refreshAssistant()
                                    }
                                }
                            }
                            is CodexEvent.ItemStarted -> {
                                val item = ev.item
                                val itemId = routedItemId(ev.threadId, itemIdOf(item))
                                if (ev.threadId == codex.threadId) {
                                    if (itemTypeOf(item) in setOf("fileChange", "commandExecution")) attemptedFileWork = true
                                    when (itemTypeOf(item)) {
                                        "agentMessage" -> reply.message(itemId, item)
                                        "commandExecution", "fileChange", "mcpToolCall", "dynamicToolCall", "collabAgentToolCall", "webSearch" -> {
                                            saveCommentary(itemId, beforeTool = true)
                                            reply.toolStarted()
                                        }
                                    }
                                    perFile.observe(item, false, rewindFiles)
                                    snapshot.observe(item, false, rewindFiles)
                                }
                                when (itemTypeOf(item)) {
                                    "collabAgentToolCall" -> progress("codex.agents", agentProgress(item), itemIdOf(item))
                                    "commandExecution" -> {
                                        val command = strOf(item, "command")
                                        startToolItem(item, "codex.exec", commandArgs(command, ev.threadId, item), itemId)
                                    }
                                    "fileChange" -> {
                                        val paths = changePaths(item["changes"])
                                        startToolItem(item, "codex.fileChange", fileChangeArgs(paths), itemId)
                                    }
                                    else -> if (itemTypeOf(item) == "mcpToolCall") {
                                        val display = mcpDisplay(item)
                                        startToolItem(item, display.name, display.args, itemId)
                                    }
                                }
                            }
                            is CodexEvent.CommandOutputDelta -> {
                                val routedId = routedItemId(ev.threadId, ev.itemId)
                                val state = activeTools[routedId] ?: run {
                                    val msgId = "tool_$routedId"
                                    val created = CodexToolState(routedId, msgId, "codex.exec", "")
                                    activeTools[routedId] = created
                                    messagePersistenceUseCase.persist(
                                        sessionId,
                                        MessageRole.TOOL,
                                        "${SessionUseCase.PENDING_TOOL_MARKER} codex.exec",
                                        id = msgId,
                                        toolCallId = routedId,
                                        toolName = "codex.exec",
                                        toolArgs = "",
                                        isError = false
                                    )
                                    setRunningTool(sessionId, msgId, RunningToolOutput(msgId, "", "codex.exec", ""))
                                    persistedToolMessage = true
                                    created
                                }
                                if (state.append(ev.delta)) setRunningTool(sessionId, state.msgId, state.preview())
                            }
                            is CodexEvent.ItemCompleted -> {
                                val item = ev.item
                                val itemId = routedItemId(ev.threadId, itemIdOf(item))
                                if (ev.threadId == codex.threadId) {
                                    perFile.observe(item, true, rewindFiles)
                                    snapshot.observe(item, true, rewindFiles)
                                }
                                if (ev.threadId != codex.threadId) when (itemTypeOf(item)) {
                                    "agentMessage", "plan", "exitedReviewMode", "reasoning" -> return@eventHandler
                                }
                                when (itemTypeOf(item)) {
                                    "collabAgentToolCall" -> progress("codex.agents", agentProgress(item), itemIdOf(item))
                                    "plan", "exitedReviewMode" -> {
                                        val content = if (itemTypeOf(item) == "plan") strOf(item, "text").ifBlank { planDraft.toString() } else strOf(item, "review")
                                        planDraft.clear()
                                        if (content.isNotBlank()) {
                                            reply.append(itemId, content)
                                            if (savedPlan.isNotEmpty() && itemTypeOf(item) == "plan") reply.markInterjection(savedPlan)
                                        }
                                        savedPlan = ""
                                        refreshAssistant(force = true)
                                    }
                                    "commandExecution" -> {
                                        val state = activeTools.remove(itemId)
                                        val command = strOf(item, "command")
                                        val output = strOf(item, "aggregatedOutput")
                                            .ifBlank { strOf(item, "output") }
                                            .ifBlank { state?.result().orEmpty() }
                                        val exitCode = (item["exitCode"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                                        val msgId = state?.msgId ?: "tool_$itemId"
                                        val content = output.ifBlank {
                                            exitCode?.let { "exit code: $it" }.orEmpty()
                                        }
                                        val failed = itemFailed(item) || (exitCode != null && exitCode != 0)
                                        if (failed) sandboxFailures.record(ev, output)
                                        if (itemSucceeded(item) && (exitCode == null || exitCode == 0)) commandSucceeded = true
                                        messagePersistenceUseCase.persist(
                                            sessionId,
                                            MessageRole.TOOL,
                                            content,
                                            id = msgId,
                                            toolCallId = itemId,
                                            toolName = "codex.exec",
                                            toolArgs = commandArgs(command, ev.threadId, item, state?.toolArgs),
                                            isError = failed
                                        )
                                        removeRunningTool(sessionId, msgId)
                                        persistedToolMessage = true
                                    }
                                    "fileChange" -> {
                                        val state = activeTools.remove(itemId)
                                        val changes = item["changes"]
                                        val paths = changePaths(changes)
                                        val failed = !itemSucceeded(item)
                                        val summary = describeFileChanges(changes).ifBlank { state?.result().orEmpty() }
                                            .ifBlank { changes?.toString().orEmpty() }
                                        val content = if (failed && summary.isNotBlank()) "文件修改失败：$summary" else summary
                                        if (!failed) generatedPaths.addAll(paths)
                                        val msgId = state?.msgId ?: "tool_$itemId"
                                        messagePersistenceUseCase.persist(
                                            sessionId,
                                            MessageRole.TOOL,
                                            content,
                                            id = msgId,
                                            toolCallId = itemId,
                                            toolName = "codex.fileChange",
                                            toolArgs = fileChangeArgs(paths),
                                            isError = failed
                                        )
                                        removeRunningTool(sessionId, msgId)
                                        persistedToolMessage = true
                                    }
                                    "reasoning" -> {
                                        reasoning.complete(itemId, item)
                                        val now = System.currentTimeMillis()
                                        updateStreamingAssistant(sessionId, streamId) {
                                            if (it.reasoningStartMs != null && it.reasoningEndMs == null) {
                                                it.copy(reasoningEndMs = now)
                                            } else it
                                        }
                                        refreshAssistant(force = true)
                                    }
                                    "agentMessage" -> {
                                        reply.message(itemId, item)
                                        saveCommentary(itemId)
                                        refreshAssistant(force = true)
                                    }
                                    else -> if (itemTypeOf(item).contains("mcp", ignoreCase = true)) {
                                        val state = activeTools.remove(itemId)
                                        val display = mcpDisplay(item)
                                        val result = display.text.ifBlank { state?.result().orEmpty() }
                                        val msgId = state?.msgId ?: "tool_$itemId"
                                        messagePersistenceUseCase.persist(
                                            sessionId, MessageRole.TOOL, result,
                                            id = msgId, toolCallId = itemId, toolName = display.name,
                                            toolArgs = state?.toolArgs?.takeIf { it.isNotBlank() } ?: display.args,
                                            isError = display.failed || itemFailed(item)
                                        )
                                        removeRunningTool(sessionId, msgId)
                                        persistedToolMessage = true
                                    }
                                }
                            }
                            is CodexEvent.TurnCompleted -> if (ev.threadId == codex.threadId && ev.turnId == expectedTurn.await()) {
                                done.complete(ev)
                            }
                            is CodexEvent.TurnFailed -> if (ev.threadId.isEmpty() ||
                                (ev.threadId == codex.threadId && ev.turnId == expectedTurn.await())) {
                                done.complete(ev)
                            }
                            is CodexEvent.Notice -> {
                                FileLogger.w(TAG, "Codex notice: ${ev.message}")
                            }
                            is CodexEvent.WorkspaceRead -> {
                                val operation = launch(start = CoroutineStart.LAZY) readWorkspace@ {
                                    try {
                                        val rules = permissionRulesRepository.loadEffectiveForProject(permissionProject)
                                        val allowed = CodexWorkspaceRead.allowed(rules) &&
                                            (agentEngineSettings.autoApprove() || codexApprovalManager.awaitApproval(PendingCodexApproval(
                                                id = JsonPrimitive(-System.nanoTime()), sessionId = sessionId,
                                                method = CodexWorkspaceRead.NAME, title = context.getString(R.string.cx_approval_read),
                                                detail = context.getString(R.string.cx_approval_read_detail, ev.path), decisions = setOf(CodexApprovalDecision.ACCEPT,
                                                    CodexApprovalDecision.DECLINE, CodexApprovalDecision.CANCEL)
                                            )) == CodexApprovalDecision.ACCEPT)
                                        if (!allowed || !codex.ownsTurn(ev.threadId, ev.turnId)) {
                                            codex.respondToolFailure(ev.requestId, "Workspace read denied")
                                            return@readWorkspace
                                        }
                                        val text = withContext(Dispatchers.IO) {
                                            check(workspaceRepository.resolveWorkspace(runContext.workspace.ref)?.let {
                                                it.available && it.path == cwd
                                            } == true)
                                            val root = checkedWorkspaceRoot(java.nio.file.Paths.get(cwd))
                                            CodexWorkspaceRead.read(root.toFile(), ev.path)
                                        }
                                        if (codex.ownsTurn(ev.threadId, ev.turnId)) codex.respondWorkspaceRead(ev.requestId, text)
                                        else codex.respondToolFailure(ev.requestId, "Turn ended")
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        codex.respondToolFailure(ev.requestId, "Workspace path unavailable or not readable")
                                    }
                                }
                                dispatchTool(ev.requestId, operation)
                            }
                            is CodexEvent.McpCall -> if (codex.ownsTurn(ev.threadId, ev.turnId)) {
                                val routedId = routedItemId(ev.threadId, "${assistantId}_${ev.requestId}")
                                val item = buildJsonObject {
                                    put("id", ev.requestId)
                                    put("type", "mcpToolCall")
                                    put("server", ev.server)
                                    put("environmentId", ev.environmentId ?: "")
                                    put("tool", ev.tool)
                                    put("arguments", ev.arguments)
                                    put("status", "inProgress")
                                }
                                val display = mcpDisplay(item)
                                val state = CodexToolState(routedId, "tool_$routedId", display.name, display.args)
                                activeTools[routedId] = state
                                messagePersistenceUseCase.persist(
                                    sessionId, MessageRole.TOOL, "${SessionUseCase.PENDING_TOOL_MARKER} ${display.name}",
                                    id = state.msgId, toolCallId = routedId, toolName = display.name,
                                    toolArgs = display.args, isContextExcluded = true
                                )
                                setRunningTool(sessionId, state.msgId, RunningToolOutput(state.msgId, "", display.name, display.args))
                                persistedToolMessage = true
                                val mcpJob = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                                    var response = CodexMcpBridge.failure().response
                                    var resultText = "MCP 调用未执行"
                                    var failed = true
                                    try {
                                        val approved = canAutoApprovePlugin(agentEngineSettings.autoApprove(), ev.tool, ev.arguments) ||
                                            codexApprovalManager.awaitApproval(PendingCodexApproval(
                                                id = JsonPrimitive(-System.nanoTime()),
                                                sessionId = sessionId,
                                                method = "mcpServer/tool/call",
                                                title = "允许 MCP 工具调用？",
                                                detail = "服务器 ${ev.server} · 工具 ${ev.tool}\n${display.args}",
                                                decisions = setOf(CodexApprovalDecision.ACCEPT, CodexApprovalDecision.DECLINE, CodexApprovalDecision.CANCEL)
                                            )
                                        ) == CodexApprovalDecision.ACCEPT
                                        if (approved && codex.ownsTurn(ev.threadId, ev.turnId)) {
                                            val output = codexBackend.callMcpTool(
                                                CodexBackend.CompactTarget(sessionId, codex.threadId.orEmpty()), ev.threadId,
                                                ev.server, ev.environmentId, ev.tool, ev.arguments, ev.turnId
                                            )
                                            response = output.response
                                            resultText = output.display
                                            failed = output.failed
                                        } else {
                                            resultText = if (approved) "MCP 工具调用所属轮次已结束" else "用户拒绝 MCP 工具调用"
                                            response = CodexBrowserTool.result(false, resultText)
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (error: Exception) {
                                        resultText = CodexMcpBridge.failure().display
                                    } finally {
                                        withContext(NonCancellable) {
                                            codex.respondMcp(ev.requestId, response)
                                            activeTools.remove(routedId, state)
                                            messagePersistenceUseCase.persist(
                                                sessionId, MessageRole.TOOL, resultText.take(8192),
                                                id = state.msgId, toolCallId = routedId, toolName = display.name,
                                                toolArgs = display.args, isError = failed, isContextExcluded = true
                                            )
                                            removeRunningTool(sessionId, state.msgId)
                                            persistedToolMessage = true
                                            messagePersistenceUseCase.invalidateHistory(sessionId)
                                        }
                                    }
                                }
                                dispatchTool(ev.requestId, mcpJob)
                            } else {
                                codex.respondMcp(ev.requestId, CodexMcpBridge.failure().response)
                            }
                            is CodexEvent.RootCall -> if (codex.ownsTurn(ev.threadId, ev.turnId) && !codex.isPlanMode) {
                                val routedId = routedItemId(ev.threadId, "${assistantId}_${ev.requestId}")
                                val args = buildJsonObject { put("command", ev.command) }
                                val display = args.toString()
                                val state = CodexToolState(routedId, "tool_$routedId", CodexRootTool.NAME, display)
                                activeTools[routedId] = state
                                messagePersistenceUseCase.persist(
                                    sessionId, MessageRole.TOOL, "${SessionUseCase.PENDING_TOOL_MARKER} ${CodexRootTool.NAME}",
                                    id = state.msgId, toolCallId = routedId, toolName = CodexRootTool.NAME,
                                    toolArgs = display, isContextExcluded = true
                                )
                                setRunningTool(sessionId, state.msgId,
                                    RunningToolOutput(state.msgId, "", CodexRootTool.NAME, display))
                                val mode = rootExecutionMode
                                val workspaceRoot = cwd
                                val operation = launch(start = CoroutineStart.LAZY) {
                                    var responseText = context.getString(R.string.root_command_unexecuted)
                                    var success = false
                                    try {
                                        val enabled = rootAccessManager.isEnabled()
                                        val workspaceAllowed = mode == RootExecutionMode.WORKSPACE_ONLY &&
                                            workspaceRepository.resolveWorkspace(runContext.workspace.ref)?.let {
                                                it.available && it.path == workspaceRoot && java.io.File(workspaceRoot).isDirectory
                                            } == true && RootWorkspaceCommandPolicy.allows(ev.command, workspaceRoot)
                                        val fullAccess = mode == RootExecutionMode.FULL_ACCESS
                                        val approved = when {
                                            !enabled -> false
                                            fullAccess || workspaceAllowed -> true
                                            else -> codexApprovalManager.awaitApproval(PendingCodexApproval(
                                                id = JsonPrimitive(-System.nanoTime()),
                                                sessionId = sessionId,
                                                method = "androidRoot/command/execute",
                                                title = context.getString(R.string.root_command_approval_title),
                                                detail = context.getString(R.string.root_command_approval_detail) +
                                                    if (mode == RootExecutionMode.WORKSPACE_ONLY) {
                                                        "\n" + context.getString(R.string.root_command_workspace_scope)
                                                    } else "",
                                                decisions = setOf(CodexApprovalDecision.ACCEPT, CodexApprovalDecision.DECLINE, CodexApprovalDecision.CANCEL),
                                                command = codexDisplayText(ev.command),
                                                threadId = ev.threadId
                                            )) == CodexApprovalDecision.ACCEPT
                                        }
                                        val currentWorkspaceAllowed = workspaceAllowed &&
                                            workspaceRepository.resolveWorkspace(runContext.workspace.ref)?.let {
                                                it.available && it.path == workspaceRoot && java.io.File(workspaceRoot).isDirectory
                                            } == true && RootWorkspaceCommandPolicy.allows(ev.command, workspaceRoot)
                                        if (approved && (!workspaceAllowed || currentWorkspaceAllowed) &&
                                            codex.ownsTurn(ev.threadId, ev.turnId) && rootAccessManager.isEnabled() &&
                                            rootAccessManager.executionMode() == mode) {
                                            val command = if (workspaceAllowed) {
                                                RootWorkspaceCommandPolicy.workingDirectoryCommand(ev.command, workspaceRoot)
                                            } else ev.command
                                            val result = rootAccessManager.execute(command, mode)
                                            responseText = buildString {
                                                append(context.getString(R.string.root_command_exit_code, result.exitCode))
                                                if (result.timedOut) {
                                                    append('\n')
                                                    append(context.getString(R.string.root_command_timed_out))
                                                }
                                                append('\n')
                                                append(result.output)
                                            }
                                            success = result.exitCode == 0
                                        } else {
                                            responseText = when {
                                                !rootAccessManager.isEnabled() -> context.getString(R.string.root_command_access_disabled)
                                                !enabled -> context.getString(R.string.root_command_access_disabled)
                                                rootAccessManager.executionMode() != mode -> context.getString(R.string.root_command_mode_changed)
                                                !workspaceAllowed && mode == RootExecutionMode.WORKSPACE_ONLY ->
                                                    context.getString(R.string.root_command_workspace_scope)
                                                else -> context.getString(R.string.root_command_denied)
                                            }
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        responseText = context.getString(R.string.root_command_execution_failed)
                                    } finally {
                                        withContext(NonCancellable) {
                                            codex.respondRoot(ev.requestId, success, responseText.take(40_000))
                                            activeTools.remove(routedId, state)
                                            messagePersistenceUseCase.persist(
                                                sessionId, MessageRole.TOOL, responseText.take(8192),
                                                id = state.msgId, toolCallId = routedId, toolName = CodexRootTool.NAME,
                                                toolArgs = display, isError = !success, isContextExcluded = true
                                            )
                                            removeRunningTool(sessionId, state.msgId)
                                            persistedToolMessage = true
                                            messagePersistenceUseCase.invalidateHistory(sessionId)
                                        }
                                    }
                                }
                                dispatchTool(ev.requestId, operation)
                            } else {
                                val reason = if (codex.isPlanMode) context.getString(R.string.root_command_plan_denied)
                                else context.getString(R.string.root_command_wrong_turn)
                                codex.respondRoot(ev.requestId, false, reason)
                            }
                            is CodexEvent.PluginCall -> if (codex.ownsTurn(ev.threadId, ev.turnId)) {
                                val operation = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                                    codexPlugins.get().handle(sessionId, ev, codex, autoApprove = agentEngineSettings.autoApprove())
                                    persistedToolMessage = true
                                }
                                dispatchTool(ev.requestId, operation)
                            } else {
                                codex.respondPlugin(ev.requestId, false, "子代理插件调用所属轮次已结束", null)
                            }
                            is CodexEvent.BrowserCall -> if (codex.ownsTurn(ev.threadId, ev.turnId)) {
                                val operation = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                                    codexBrowser.get().handle(sessionId, browserToken, codex, ev,
                                        autoApprove = agentEngineSettings.autoApprove(),
                                        autoApproveStillEnabled = { agentEngineSettings.autoApprove() },
                                        fullAccessForExport = {
                                            // 本轮开始和回传时都必须已启用完整 Root 权限。
                                            rootEnabled && rootExecutionMode == RootExecutionMode.FULL_ACCESS &&
                                                rootAccessManager.isEnabled() &&
                                                rootAccessManager.executionMode() == RootExecutionMode.FULL_ACCESS
                                        })
                                    persistedToolMessage = true
                                }
                                dispatchTool(ev.requestId, operation)
                            } else {
                                codex.respondBrowser(ev.requestId, false, "子代理浏览器调用所属轮次已结束", null)
                            }
                            is CodexEvent.ApprovalRequested -> {
                                val req = ev.request
                                val reqThread = (req.params["threadId"] as? JsonPrimitive)?.contentOrNull
                                val reqTurn = (req.params["turnId"] as? JsonPrimitive)?.contentOrNull
                                if (reqThread == null || !codex.ownsTurn(reqThread, reqTurn)) {
                                    codex.respond(req, req.declined())
                                    return@eventHandler
                                }
                                pendingApprovals.incrementAndGet()
                                val needsManualApproval = sandboxFailures.requiresReview(req)
                                launch {
                                    var response = req.declined()
                                    try {
                                        val rules = permissionRulesRepository.loadEffectiveForProject(permissionProject)
                                        val ruleDecision = CodexPermissionRules.decision(req, rules)
                                        val answer = if (ruleDecision == PermissionDecision.DENY) req.declined()
                                        else codexApprovalManager.reply(sessionId, req,
                                            allowedByRule = ruleDecision == PermissionDecision.ALLOW,
                                            sandboxFailed = needsManualApproval,
                                            label = context::getString)
                                        if (codex.ownsTurn(reqThread, reqTurn)) response = answer
                                    } finally {
                                        codex.respond(req, response)
                                        lastProgress.set(System.nanoTime())
                                        pendingApprovals.decrementAndGet()
                                    }
                                }
                            }
                            else -> Unit
                        }
                        lastProgress.set(System.nanoTime())
                    }
                }
                val startedAt = System.currentTimeMillis()
                var usageStatus = "error"
                try {
                    checkAttachments()
                    val canSee = inputImages.isEmpty() || codexBackend.supportsImageInput(sessionId, codex) != false
                    val documents = if (attachments.isEmpty()) "" else withContext(Dispatchers.IO) {
                        codexDocumentInput(attachments, cwd)
                    }
                    val imageNotice = if (canSee) "" else {
                        val notice = "当前模型未开启图片输入，本轮仅提供图片路径。可在模型设置开启图片输入，或切换到支持图片的模型。"
                        progress("codex.model", notice)
                        "\n\n$notice 请勿声称已看到图片内容。"
                    }
                    val rootContext = context.getString(when {
                        !rootEnabled -> R.string.root_session_instruction_disabled
                        rootExecutionMode == RootExecutionMode.WORKSPACE_ONLY -> R.string.root_session_instruction_workspace
                        rootExecutionMode == RootExecutionMode.FULL_ACCESS -> R.string.root_session_instruction_full
                        else -> R.string.root_session_instruction_enabled
                    })
                    val outboundText = if (!includesFiles && modelRequest.takeWhile { !it.isWhitespace() } == "/goal") {
                        modelRequest
                    } else modelRequest + "\n\n" + rootContext + documents + imageNotice
                    aiLogSequence = AILogger.logRequest(
                        sessionId, "Codex CLI", selection?.model ?: "Codex", "turn/start", "stdio://app-server", outboundText
                    )
                    val turnId = codex.startTurn(outboundText,
                        fast = selection?.fast == true, images = if (canSee) inputImages else emptyList(),
                        hasAttachments = includesFiles)
                    expectedTurn.complete(turnId)
                    if (turnId.isEmpty()) {
                        reply.append("goal", codex.goalResult)
                        done.complete(CodexEvent.TurnCompleted(codex.threadId.orEmpty(), turnId, "completed"))
                    }
                    val insertions = launch {
                        for (req in inbox) {
                            if (done.isCompleted || codex.activeTurnId != turnId) break
                            if (_queuedRequests.value[sessionId].orEmpty().none { it === req }) continue
                            var fallback = QueueDelivery.NextTurn
                            try {
                                deliverQueuedInterjection(
                                    steer = {
                                        check(req.projectRoot.isBlank() || req.projectRoot == cwd)
                                        val images = req.inputImages
                                        val files = req.inputAttachments
                                        check(images.isEmpty() || codexBackend.supportsImageInput(sessionId, codex) != false)
                                        checkAttachments(files, images)
                                        val text = if (files.isEmpty()) req.outboundText() else withContext(Dispatchers.IO) {
                                            req.outboundText() + codexDocumentInput(files, cwd)
                                        }
                                        currentCoroutineContext().ensureActive()
                                        check(!done.isCompleted && codex.activeTurnId == turnId)
                                        fallback = QueueDelivery.Unconfirmed
                                        try {
                                            check(withTimeoutOrNull(15_000L) {
                                                codex.steer(text, turnId, req.id, images)
                                            } != null)
                                        } catch (e: CodexException) {
                                            if (e.rpcCode != null) fallback = QueueDelivery.NextTurn
                                            throw e
                                        }
                                    },
                                    dequeue = { finishInterjection(sessionId, req, null) },
                                    persist = {
                                        if (req.persistUserMessage && !req.isAutoTrigger) withContext(NonCancellable) {
                                            eventLock.withLock {
                                                refreshAssistant(force = true)
                                                val preceding = streamingAssistants.value[sessionId]?.takeIf {
                                                    it.messageId == streamId && (it.content.hasVisibleContent() || it.reasoning.hasVisibleContent())
                                                }
                                                messagePersistenceUseCase.persistInterjection(sessionId, req, preceding)
                                                if (preceding != null) {
                                                    reply.markInterjection()
                                                    savedSummary = reasoning.toString()
                                                    savedPlan = planDraft.toString()
                                                    streamId = UUID.randomUUID().toString()
                                                    updateStreamingAssistant(sessionId, streamId) { it }
                                                }
                                            }
                                            messagePersistenceUseCase.invalidateHistory(sessionId)
                                            sessionUseCase.touch(sessionId, messagePersistenceUseCase.nextTimestamp())
                                        }
                                        lastProgress.set(System.nanoTime())
                                    },
                                    warn = { FileLogger.w(TAG, it) }
                                )
                            } finally {
                                finishInterjection(sessionId, req, fallback)
                            }
                        }
                    }
                    var expiredIdle = false
                    var lastProbe = lastProgress.get()
                    var missedProbeAt: Long? = null
                    var checkedProgress: Long? = null
                    val end = withTimeoutOrNull(30 * 60 * 1000L) {
                        while (!done.isCompleted) {
                            withTimeoutOrNull(15_000L) { done.join() }
                            if (done.isCompleted) break
                            if (codex.disconnected.isCompleted) {
                                done.complete(CodexEvent.TurnFailed("", "", codex.disconnected.await()))
                                break
                            }
                            val progressAt = lastProgress.get()
                            if (pendingApprovals.get() != 0) continue
                            val now = System.nanoTime()
                            val idleMs = (now - maxOf(progressAt, lastProbe)) / 1_000_000L
                            val expired = idleMs >= codex.turnIdleMs
                            // 结束通知可能丢失。每段静默提前核对一次，不提前中断仍在运行的任务。
                            if (!expired && (idleMs < 30_000L || checkedProgress == progressAt || activeTools.isNotEmpty())) continue
                            checkedProgress = progressAt
                            if (expired) lastProbe = now
                            val saved = codex.latestTurn(turnId)
                            if (done.isCompleted || lastProgress.get() != progressAt || pendingApprovals.get() != 0) continue
                            val thread = codex.threadId.orEmpty()
                            when (saved?.let { strOf(it, "status") }) {
                                "completed" -> done.complete(CodexEvent.TurnCompleted(thread, turnId, "completed", saved))
                                "failed", "interrupted" -> done.complete(CodexEvent.TurnFailed(thread, turnId,
                                    context.getString(R.string.chat_turn_interrupted)))
                                else -> {
                                    if (!expired) continue
                                    if (activeTools.isEmpty() || (saved == null && missedProbeAt == progressAt)) {
                                        expiredIdle = true
                                        break
                                    }
                                    missedProbeAt = if (saved == null) progressAt else null
                                }
                            }
                        }
                        if (done.isCompleted) done.await() else null
                    }
                    inbox.close()
                    insertions.join()
                    collector.cancel()
                    if (end == null) withTimeoutOrNull(2_000L) { codex.interrupt() }
                    collector.join()
                    codex.retireTurn(turnId)
                    finishMembers()
                    flushDiffs(force = true)
                    finalizeActiveTools()
                    val completed = end as? CodexEvent.TurnCompleted
                    val answer = if (completed?.status == "completed") {
                        completedTurnReply(completed.turn, turnId, reply) ?: reply.result()
                            ?: completedTurnReply(codex.latestTurn(turnId), turnId, reply)
                    } else null
                    val failure = when {
                        end is CodexEvent.TurnFailed -> codexDisplayText(end.message).ifBlank { context.getString(R.string.chat_turn_interrupted) }
                        end == null && expiredIdle -> context.getString(R.string.chat_turn_idle, codex.turnIdleMs / 1000)
                        end == null -> context.getString(R.string.chat_turn_timeout)
                        answer == null -> context.getString(if (persistedToolMessage) R.string.chat_turn_no_result else R.string.chat_turn_no_reply)
                        else -> null
                    }
                    if (completed != null && failure == null) {
                        if (snapshot.ready()) rewindSnapshots[sessionId] = snapshot
                        perFile.available().takeIf { it.isNotEmpty() }?.let { fileSnapshots[sessionId] = it }
                    }
                    val artifacts = if (artifactWorkspace != null && artifactWorkspace == workspaceRepository.activeWorkspace()) {
                        withContext(Dispatchers.IO) {
                            if (commandSucceeded || (failure != null && attemptedFileWork)) {
                                generatedPaths.addAll(generatedFiles?.changedPaths().orEmpty())
                            }
                            codexArtifacts(answer.orEmpty(), cwd, generatedPaths.toList())
                        }
                    } else emptyList()
                    val content = answer ?: buildString {
                        append(context.getString(R.string.chat_turn_incomplete_detail, failure.orEmpty()))
                        if (artifacts.isNotEmpty()) append("\n\n").append(context.getString(R.string.chat_turn_partial_files))
                        val partial = draftText().trim()
                        if (partial.isNotBlank()) append("\n\n").append(context.getString(R.string.chat_turn_partial, partial))
                    }
                    val reasoningText = reasoning.toString().removePrefix(savedSummary).trim()
                    AILogger.logResponse(sessionId, "Codex CLI", mapOf(
                        "response" to answer.orEmpty(),
                        "reasoning" to reasoningText,
                        "error" to failure
                    ), aiLogSequence)
                    messagePersistenceUseCase.persist(
                        sessionId, MessageRole.ASSISTANT, content, id = streamId,
                        reasoning = reasoningText.ifBlank { null }, attachments = artifacts,
                        isError = failure != null, isContextExcluded = failure != null
                    )
                    messagePersistenceUseCase.invalidateHistory(sessionId)
                    val settledAt = System.currentTimeMillis()
                    updateStreamingAssistant(sessionId, streamId) {
                        it.copy(
                            content = content, reasoning = reasoningText, settled = true, persisted = true, isProgress = false,
                            reasoningEndMs = if (it.reasoningStartMs != null && it.reasoningEndMs == null) settledAt else it.reasoningEndMs
                        )
                    }
                    if (failure != null) {
                        if (end is CodexEvent.TurnFailed && end.interrupted) usageStatus = "cancelled"
                        setAgentState(sessionId, AgentUIState.Error(failure))
                    } else {
                        usageStatus = "success"
                        setAgentState(sessionId, AgentUIState.Result(WorkflowStatus.SUCCESS))
                        if (runCatching { agentSoundSettings.isEnabled() }.getOrDefault(false)) {
                            withContext(Dispatchers.Main.immediate) {
                                if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                                    showAgentCompletedNotification(sessionId, request)
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    usageStatus = "cancelled"
                    throw e
                } finally {
                    withContext(NonCancellable) {
                        inbox.cancel()
                        collector.cancel()
                        if (expectedTurn.isCompleted && expectedTurn.await().isNotEmpty() && !done.isCompleted &&
                            codex.activeTurnId == expectedTurn.await()) {
                            withTimeoutOrNull(2_000L) { codex.interrupt() }
                            codex.retireTurn(expectedTurn.await())
                        }
                        collector.join()
                        executionBackendRegistry.browserWorkspaceState.clearChatPreview(sessionId)
                        finishMembers()
                        if (expectedTurn.isCompleted && expectedTurn.await().isNotEmpty()) {
                            recordCodexUsage(sessionId, codex, expectedTurn.await(), usageStatus, startedAt)
                        }
                        if (usageStatus != "cancelled" || sessionId !in _cancellingSessions.value) {
                            finalizeActiveTools()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AILogger.logError(sessionId, "Codex CLI", e, aiLogSequence)
                FileLogger.e(TAG, "Codex 轮次失败", e)
                setAgentState(sessionId, AgentUIState.Error(e.message ?: "Codex 轮次失败"))
            } finally {
                withContext(NonCancellable) {
                    openedSession?.let { codexBackend.releaseRun(sessionId, it) }
                    sessionUseCase.finishRunRecovery(sessionId, userMsgId)
                }
            }
        }
        synchronized(sessionJobs) {
            if (isSessionBusy(sessionId)) {
                job.cancel()
                return null
            }
            sessionJobs[sessionId] = job
            interjections[sessionId] = inbox
            trackLocalJob(sessionId, job)
            job.invokeOnCompletion {
                synchronized(sessionJobs) {
                    inbox.cancel()
                    interjections.remove(sessionId, inbox)
                }
                finishCodexRun(sessionJobs, _cancellingSessions, sessionId, job) {
                    _queuedRequests.update { all ->
                        val queue = all[sessionId] ?: return@update all
                        all + (sessionId to queue.map {
                            if (it.delivery == QueueDelivery.Inserting) it.copy(delivery = QueueDelivery.NextTurn) else it
                        })
                    }
                    if (job.isCancelled) setAgentState(sessionId, AgentUIState.Idle)
                    clearStreamingAssistant(sessionId, keepSettled = true)
                    _runningTools.update { it - sessionId }
                    setPreparingTool(sessionId, null)
                    setCompacting(sessionId, false)
                    setRetryState(sessionId, null)
                    setRequestQueueState(sessionId, null)
                    setKeySwitchState(sessionId, null)
                    processNextInQueue(sessionId)
                }
            }
            job.start()
        }
        return job
    }

    fun executeAgentRequestStream(
        request: String,
        modelRequest: String = request,
        currentFile: String? = null,
        selectedCode: String? = null,
        projectRoot: String = "",
        inputImages: List<AgentImage> = emptyList(),
        inputAttachments: List<AgentAttachment> = emptyList(),
        targetSessionId: String? = null,
        isAutoTrigger: Boolean = false,
        persistUserMessage: Boolean = true,
        skipTitleUpdate: Boolean = false,
        notificationSeqs: List<Long> = emptyList()
    ): Job? {
        val sessionId = targetSessionId ?: return null
        // 会话忙时保持原有「入队」语义，等占用方结束后再解析固定的工作区上下文。
        if (isSessionBusy(sessionId)) return null
        // AiCodeX 只使用 Codex 引擎：把这一轮交给外部 `codex app-server`，与自带引擎共用会话 / 消息表。
        return launchCodexTurn(
            request = request,
            modelRequest = modelRequest,
            attachments = inputAttachments,
            projectRoot = projectRoot,
            sessionId = sessionId,
            persistUserMessage = persistUserMessage,
            isAutoTrigger = isAutoTrigger,
            inputImages = inputImages
        )
    }

    private companion object {
        const val TAG = "AgentRunManager"
        const val AGENT_COMPLETE_CHANNEL = "agent_complete"
        const val AGENT_COMPLETE_NOTIFICATION_ID = 100
        const val MAX_SUBAGENT_CARDS = 50
        const val MAX_GOAL_EMPTY_TURNS = 3
        const val MAX_GOAL_CHARS = 2000
        const val KEEPALIVE_TIMEOUT_MS = 60 * 60 * 1000L
        const val WAKE_LOCK_RENEW_MARGIN_MS = 10 * 60 * 1000L
        val TASK_NOTIFICATION_TITLE_REGEX = Regex("<title>([^<]+)</title>")
    }
}

internal fun finishCodexRun(
    jobs: ConcurrentHashMap<String, Job>,
    cancelling: MutableStateFlow<Set<String>>,
    sessionId: String,
    owner: Job,
    cleanup: () -> Unit
) = synchronized(jobs) {
    if (jobs.remove(sessionId, owner)) {
        cancelling.update { it - sessionId }
        cleanup()
    }
}

internal suspend fun collectCodexEvents(
    events: Flow<CodexEvent>,
    done: CompletableDeferred<CodexEvent>,
    eventLock: Mutex = Mutex(),
    handle: suspend (CodexEvent) -> Unit
) = coroutineScope {
    // 审批和工具可能长期挂起，传输断开必须能独立唤醒轮次等待者。
    val queue = Channel<CodexEvent>(256)
    val consumer = launch { for (event in queue) eventLock.withLock { handle(event) } }
    try {
        events.collect { event ->
            if (event is CodexEvent.TurnFailed && event.threadId.isEmpty() && event.turnId.isEmpty()) {
                done.complete(event)
            } else {
                if (withTimeoutOrNull(2_000L) { queue.send(event) } == null) {
                    throw IllegalStateException("Codex 事件处理超时")
                }
            }
        }
    } finally {
        queue.cancel()
        consumer.cancel()
    }
}

internal fun requestInterjection(
    queues: MutableStateFlow<Map<String, List<QueuedRequest>>>, sessionId: String, id: String,
    inbox: Channel<QueuedRequest>?
): Boolean {
    val request = queues.value[sessionId]?.firstOrNull { it.id == id } ?: return false
    if (request.delivery == QueueDelivery.Inserting) return false
    if (inbox != null && !request.requiresNewTurn && request.delivery != QueueDelivery.NextTurn) {
        val pending = request.copy(delivery = QueueDelivery.Inserting)
        queues.update { all ->
            val queue = all[sessionId] ?: return@update all
            all + (sessionId to queue.map { if (it === request) pending else it })
        }
        if (inbox.trySend(pending).isSuccess) return false
    }
    queues.update { all ->
        val queue = all[sessionId] ?: return@update all
        if (queue.none { it.id == id }) return@update all
        all + (sessionId to (listOf(request.copy(delivery = QueueDelivery.NextTurn)) + queue.filterNot { it.id == id }))
    }
    return true
}

internal suspend fun deliverQueuedInterjection(
    steer: suspend () -> Unit,
    dequeue: () -> Unit,
    persist: suspend () -> Unit,
    warn: (String) -> Unit
) {
    try {
        steer()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        warn("Codex 插话未确认，检查队列")
        return
    }

    dequeue()
    try {
        persist()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        warn("Codex 插话已确认，本地历史更新失败，不重发")
    }
}
