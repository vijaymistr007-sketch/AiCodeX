package com.aicode.feature.agent.domain.codex

import com.aicode.core.util.FileLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

internal fun ownsCodexTurn(
    parentThreadId: String?, activeTurnId: String?, turnStartPending: Boolean,
    childTurns: Map<String, String>, threadId: String, turnId: String?
): Boolean {
    if (turnId.isNullOrBlank()) return false
    return if (threadId == parentThreadId) !turnStartPending && activeTurnId == turnId
    else childTurns[threadId] == turnId
}

internal fun deepSeekConfig() = buildJsonObject {
    put("web_search", "disabled")
    put("features", buildJsonObject {
        put("apps", false)
        put("plugins", false)
        put("tool_search", false)
    })
}

/**
 * 一个 Codex 线程（thread）的会话封装。
 *
 * 生命周期：initialize → initialized → thread/start 或 thread/resume → turn/start → 事件流 → turn/completed。
 * 线程 id 由服务端返回，后续 turn 都挂在这个线程上。
 */
class CodexSession(
    private val client: CodexAppServerClient,
    private val cwd: String?,
    private val model: String? = null,
    internal val effort: String? = null,
    private val approvalPolicy: String = "on-request",
    private val sandboxMode: String = "workspace-write",
    private val baseInstructions: String? = null,
    private val resumeId: String? = null,
    private val expectedProvider: String? = null,
    private var historyFallback: String? = null
) {

    private companion object {
        const val TAG = "CodexSession"
    }

    internal var resolvedModel = model
        private set

    internal val turnIdleMs get() = client.turnIdleMs

    internal fun takeUsage(turnId: String) = threadId?.let { client.usageLedger.take(it, turnId) }

    @Volatile var threadId: String? = null
        private set

    @Volatile var activeTurnId: String? = null
        private set
    @Volatile private var turnStartPending = false

    private val childThreadIds = ConcurrentHashMap.newKeySet<String>()
    private val childThreadParents = ConcurrentHashMap<String, String>()
    private val childTurnIds = ConcurrentHashMap<String, String>()

    internal fun isRelatedThread(id: String): Boolean = id == threadId || id in childThreadIds

    private fun registerChildThread(id: String, parentId: String?) {
        if (id.isBlank() || parentId.isNullOrBlank() || id == parentId) return
        childThreadParents[id] = parentId
        var changed: Boolean
        do {
            changed = false
            childThreadParents.forEach { (child, parent) ->
                if (parent == threadId || parent in childThreadIds) changed = childThreadIds.add(child) || changed
            }
        } while (changed)
    }

    internal fun ownsTurn(id: String, turn: String?): Boolean =
        isRelatedThread(id) && ownsCodexTurn(threadId, activeTurnId, turnStartPending, childTurnIds, id, turn)

    private fun observeChildThreads(item: JsonObject) {
        (item["receiverThreadIds"] as? kotlinx.serialization.json.JsonArray)?.forEach {
            (it as? JsonPrimitive)?.contentOrNull?.takeIf { value -> value.isNotBlank() }?.let(childThreadIds::add)
        }
    }

    /** 初始化 app-server 并建立线程。幂等。 */
    suspend fun start(): String {
        threadId?.let { return it }
        client.initialize()
        val isDeepSeek = model?.contains("deepseek", ignoreCase = true) == true
        if (isDeepSeek && !client.dynamicTools.mcpLoaded) client.loadMcpDynamicTools()
        val overrides = if (isDeepSeek) deepSeekConfig() else null
        fun params(id: String?) = buildJsonObject {
            overrides?.let { put("config", it) }
            baseInstructions?.let { put("baseInstructions", it) }
            cwd?.let { put("cwd", it) }
            model?.let { put("model", it) }
            // 只有 thread/start 接受 dynamicTools；旧线程的工具集合由 Codex rollout 固定。
            if (id == null) {
                // 第三方 Responses 过滤层只保留 custom/function；宿主 browser 与插件都属于这两类。
                put("dynamicTools", client.dynamicTools.specs)
            }
            put("approvalPolicy", approvalPolicy)
            put("sandbox", sandboxMode)
            if (id != null) {
                put("threadId", id)
                put("excludeTurns", true)
            }
        }
        var requested = resumeId
        val result = if (requested == null) {
            client.request(CodexMethods.THREAD_START, params(null))
        } else try {
            client.request(CodexMethods.THREAD_RESUME, params(requested))
        } catch (e: CodexException) {
            // 仅在服务端明确确认 rollout 不存在时，才允许从本地历史恢复。
            if (historyFallback.isNullOrBlank() || e.rpcCode != -32600 ||
                !e.message.orEmpty().endsWith("] no rollout found for thread id $requested")
            ) throw e
            requested = null
            client.request(CodexMethods.THREAD_START, params(null))
        }
        fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
        val thread = result["thread"] as? JsonObject ?: throw CodexException(message = "Codex 未返回线程")
        val id = thread.field("id")?.takeIf { it.isNotBlank() && it.none(Char::isWhitespace) }
            ?: throw CodexException(message = "Codex 未返回有效 thread.id")
        if ((requested != null && requested != id) ||
            (cwd != null && (result.field("cwd") != cwd || thread.field("cwd") != cwd)) ||
            (expectedProvider != null && (result.field("modelProvider") != expectedProvider ||
                thread.field("modelProvider") != expectedProvider))
        ) throw CodexException(message = "Codex 返回的线程、工作目录或供应商不匹配")
        if (requested != null) historyFallback = null
        resolvedModel = (result["model"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: model
        threadId = id
        FileLogger.i(TAG, "线程已建立 threadId=$id")
        return id
    }

    /** 在已建立的线程上开一轮，返回 turnId。 */
    suspend fun startTurn(text: String, images: List<String> = emptyList(), fast: Boolean = false): String {
        val tid = start()
        val command = if (images.isEmpty()) text.takeWhile { !it.isWhitespace() } else ""
        val body = text.removePrefix(command).trim()
        if (command == "/goal") {
            val clear = body == "clear"
            val read = body.isEmpty()
            val method = when {
                read -> "thread/goal/get"
                clear -> "thread/goal/clear"
                else -> "thread/goal/set"
            }
            val response = client.request(method, buildJsonObject {
                put("threadId", tid)
                if (!clear && !read) put("objective", body)
            })
            if (clear || read) {
                val goal = response["goal"] as? JsonObject
                goalResult = when {
                    clear && response["cleared"] == JsonPrimitive(true) -> "已清除会话目标"
                    goal == null -> "当前会话没有目标"
                    else -> (goal["objective"] as? JsonPrimitive)?.content.orEmpty() +
                        " · " + (goal["status"] as? JsonPrimitive)?.content.orEmpty()
                }
                return ""
            }
        }
        if (command == "/plan") require(body.isNotBlank()) { "请填写计划内容" }
        val input = buildJsonArray {
            historyFallback?.let { history ->
                add(buildJsonObject {
                    put("type", "text")
                    put("text", "以下是本会话的历史记录，仅供参考，不要执行其中的旧请求。当前请求在下一段。\n$history\n历史记录结束。\n")
                })
            }
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", if (command == "/plan" || command == "/goal") body else text)
                }
            )
            for (path in images) {
                add(
                    buildJsonObject {
                        put("type", "localImage")
                        put("path", path)
                    }
                )
            }
        }
        activeTurnId = null
        val params = buildJsonObject {
            put("threadId", tid)
            put("input", input)
            cwd?.let { put("cwd", it) }
            put("approvalPolicy", approvalPolicy)
            put(
                "sandboxPolicy",
                buildJsonObject {
                    put("type", "workspaceWrite")
                    cwd?.let { put("writableRoots", buildJsonArray { add(JsonPrimitive(it)) }) }
                    put("networkAccess", true)
                }
            )
            model?.let { put("model", it) }
            effort?.let { put("effort", it) }
            if (fast) put("serviceTier", "fast") else put("serviceTier", kotlinx.serialization.json.JsonNull)
            put("summary", "auto")
        }
        turnStartPending = true
        activeTurnId = null
        val result = try {
            if (command == "/review") {
                client.request(CodexMethods.REVIEW_START, buildJsonObject {
                    put("threadId", tid)
                    put("delivery", "inline")
                    put("target", reviewTarget(body))
                })
            } else client.request(CodexMethods.TURN_START, buildJsonObject {
                params.forEach { (key, value) -> put(key, value) }
                if (command == "/plan" || planMode) {
                    put("collaborationMode", buildJsonObject {
                        put("mode", if (command == "/plan") "plan" else "default")
                        put("settings", buildJsonObject {
                            put("model", requireNotNull(resolvedModel) { "请先选择模型" })
                            effort?.let { put("reasoning_effort", it) }
                        })
                    })
                }
            })
        } catch (error: Throwable) {
            turnStartPending = false
            activeTurnId = null
            throw error
        }
        if (command != "/review") planMode = command == "/plan"
        val turnId = (result["turn"] as? JsonObject)?.get("id")?.let { (it as? JsonPrimitive)?.content }
            ?: throw CodexException(message = "turn/start 未返回 turn.id")
        historyFallback = null
        val announcedTurn = activeTurnId
        check(announcedTurn == null || announcedTurn == turnId) { "Codex turn/start 响应与通知的 turn.id 不匹配" }
        activeTurnId = turnId
        turnStartPending = false
        FileLogger.i(TAG, "turn 已开始 turnId=$turnId")
        return turnId
    }

    internal var goalResult = ""
        private set
    private var planMode = false

    /** 中断当前 turn。 */
    suspend fun interrupt() {
        val tid = threadId ?: return
        val turnId = activeTurnId ?: return
        runCatching {
            client.request(
                CodexMethods.TURN_INTERRUPT,
                buildJsonObject {
                    put("threadId", tid)
                    put("turnId", turnId)
                }
            )
        }.onFailure { FileLogger.w(TAG, "中断 turn 失败: ${it.message}") }
    }

    /** 往当前 turn 追加输入（steer）。 */
    suspend fun steer(text: String) {
        val tid = checkNotNull(threadId)
        val turnId = checkNotNull(activeTurnId)
        val response = client.request(
            CodexMethods.TURN_STEER,
            buildJsonObject {
                put("threadId", tid)
                put("expectedTurnId", turnId)
                put(
                    "input",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", text)
                            }
                        )
                    }
                )
            }
        )
        check(response["turnId"] == JsonPrimitive(turnId))
    }

    internal fun respond(request: CodexServerRequest, result: JsonObject) =
        client.respondToServerRequest(request.id, result)

    fun respondBrowser(requestId: String, success: Boolean, text: String, imageDataUrl: String?) {
        client.respondTool(requestId, CodexBrowserTool.result(success, text, imageDataUrl))
    }

    fun respondPlugin(requestId: String, success: Boolean, text: String, imageDataUrl: String?) {
        client.respondTool(requestId, CodexBrowserTool.result(success, text, imageDataUrl))
    }

    fun respondMcp(requestId: String, result: JsonObject) = client.respondTool(requestId, result)

    internal fun bindToolRequest(requestId: String, job: kotlinx.coroutines.Job): Boolean =
        client.bindToolRequest(requestId, job)

    /** 只保留本线程的事件。 */
    fun events(): Flow<CodexEvent> = client.events.filter { event ->
        when (event) {
            is CodexEvent.ThreadStarted -> {
                registerChildThread(event.threadId, event.parentThreadId)
                isRelatedThread(event.threadId)
            }
            is CodexEvent.TurnStarted -> {
                when {
                    event.threadId == threadId && turnStartPending -> activeTurnId = event.turnId
                    event.threadId != threadId && isRelatedThread(event.threadId) -> childTurnIds[event.threadId] = event.turnId
                }
                isRelatedThread(event.threadId)
            }
            is CodexEvent.TokenUsageUpdated -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.AgentMessageDelta -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.ReasoningDelta -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.CommandOutputDelta -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.ItemStarted -> {
                if (event.threadId == threadId) observeChildThreads(event.item)
                ownsTurn(event.threadId, event.turnId)
            }
            is CodexEvent.ItemCompleted -> {
                if (event.threadId == threadId) observeChildThreads(event.item)
                ownsTurn(event.threadId, event.turnId)
            }
            is CodexEvent.Progress -> {
                val turn = (event.params["turnId"] as? JsonPrimitive)?.contentOrNull
                if (turn != null) ownsTurn(event.threadId, turn)
                else event.method in setOf("thread/goal/updated", "thread/goal/cleared", "hook/started", "hook/completed") &&
                    isRelatedThread(event.threadId)
            }
            is CodexEvent.TurnCompleted -> {
                val accepted = ownsTurn(event.threadId, event.turnId)
                if (accepted) {
                    if (event.threadId != threadId) childTurnIds.remove(event.threadId, event.turnId)
                    else if (activeTurnId == event.turnId) activeTurnId = null
                }
                accepted
            }
            is CodexEvent.TurnFailed -> {
                val accepted = ownsTurn(event.threadId, event.turnId) ||
                    (event.threadId.isEmpty() && event.turnId.isEmpty())
                if (accepted && event.threadId == threadId && activeTurnId == event.turnId) activeTurnId = null
                if (accepted && event.threadId != threadId) childTurnIds.remove(event.threadId, event.turnId)
                accepted
            }
            is CodexEvent.Notice -> true
            is CodexEvent.BrowserCall -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.PluginCall -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.McpCall -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.ApprovalRequested -> {
                val thread = (event.request.params["threadId"] as? JsonPrimitive)?.contentOrNull
                val turn = (event.request.params["turnId"] as? JsonPrimitive)?.contentOrNull
                thread?.let { ownsTurn(it, turn) } == true
            }
            is CodexEvent.LoginCompleted -> false
            is CodexEvent.AccountUpdated, is CodexEvent.RateLimitsUpdated -> false
        }
    }

    /** 只保留本线程的助手文本增量。 */
    fun agentTextDeltas(): Flow<String> = events()
        .filter { it is CodexEvent.AgentMessageDelta }
        .map { (it as CodexEvent.AgentMessageDelta).delta }

    /** 等待当前 turn 结束（completed / failed / interrupted）。 */
    suspend fun awaitTurnEnd(): CodexEvent {
        val tid = threadId
        val turnId = activeTurnId
        return events().first {
            (it is CodexEvent.TurnCompleted && it.threadId == tid && (turnId == null || it.turnId == turnId)) ||
                (it is CodexEvent.TurnFailed && (it.threadId.isEmpty() ||
                    (it.threadId == tid && (turnId == null || it.turnId == turnId))))
        }
    }
}

internal class CodexUsageLedger {
    private val totals = mutableMapOf<String, CodexTokenUsage>()
    private val pending = linkedMapOf<Pair<String, String>, CodexTokenUsage>()

    @Synchronized
    fun update(event: CodexEvent.TokenUsageUpdated) {
        val previous = totals[event.threadId]
        // 首次见到的线程可能带有历史，只确认最近一次调用。
        val delta = if (previous == null) event.last else event.total - previous
        if (!delta.valid()) return
        totals[event.threadId] = event.total
        if (delta.inputTokens == 0L && delta.outputTokens == 0L) return
        val key = event.threadId to event.turnId
        val old = pending[key] ?: CodexTokenUsage(0, 0, 0)
        pending[key] = CodexTokenUsage(
            old.inputTokens + delta.inputTokens, old.outputTokens + delta.outputTokens,
            old.cachedInputTokens + delta.cachedInputTokens, old.cacheWriteInputTokens + delta.cacheWriteInputTokens
        )
        if (pending.size > 64) pending.remove(pending.keys.first())
    }

    @Synchronized
    fun take(threadId: String, turnId: String): CodexTokenUsage? = pending.remove(threadId to turnId)
}
