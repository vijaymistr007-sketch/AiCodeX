package com.aicode.feature.agent.domain.codex

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.model.AgentImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private fun JsonObject.routeId(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }
    ?.content?.takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }

internal fun ownsCodexTurn(
    parentThreadId: String?, activeTurnId: String?,
    childTurns: Map<String, String>, threadId: String, turnId: String?
): Boolean {
    if (parentThreadId.isNullOrBlank() || activeTurnId.isNullOrBlank() || threadId.isBlank() ||
        turnId.isNullOrBlank() || turnId.any(Char::isWhitespace)) return false
    return if (threadId == parentThreadId) activeTurnId == turnId
    else childTurns[threadId] == turnId
}

internal fun codexImageInput(image: AgentImage): JsonObject {
    require(image.mimeType in setOf("image/jpeg", "image/png", "image/webp", "image/gif") && image.base64Data.isNotBlank()) {
        "图片不可读取，请重新添加图片"
    }
    return buildJsonObject {
        put("type", "image")
        put("url", "data:${image.mimeType};base64,${image.base64Data}")
    }
}

internal fun deepSeekConfig() = buildJsonObject {
    put("web_search", "disabled")
    // 整表覆盖 features 会丢掉启动参数里的子代理并发上限。
    put("agents.enabled", true)
    put("features.apps", false)
    put("features.plugins", false)
    put("features.tool_search", false)
    put("features.multi_agent_v2.enabled", true)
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
    autoReview: Boolean = false,
    private val sandboxMode: String = "workspace-write",
    private val baseInstructions: String? = null,
    private val resumeId: String? = null,
    private val expectedProvider: String? = null,
    private var historyFallback: String? = null,
    internal val imageInput: Boolean? = null,
    private val team: Boolean = false
) {

    private companion object {
        const val TAG = "CodexSession"
    }

    private val reviewer = if (autoReview) "auto_review" else "user"

    internal var resolvedModel = model
        private set

    internal val turnIdleMs get() = client.turnIdleMs
    internal val disconnected get() = client.disconnected

    internal suspend fun latestTurn(expectedId: String): JsonObject? {
        val thread = threadId ?: return null
        if (expectedId.isBlank() || disconnected.isCompleted) return null
        return try {
            kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                val page = client.request("thread/turns/list", buildJsonObject {
                    put("threadId", thread)
                    put("limit", 1)
                    put("itemsView", "full")
                }, closeOnFailure = false)
                val turn = (page["data"] as? JsonArray)?.singleOrNull() as? JsonObject
                turn?.takeIf { threadId == thread && it.routeId("id") == expectedId }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            FileLogger.w(TAG, "Turn history unavailable: ${e.javaClass.simpleName}")
            null
        }
    }

    internal fun takeUsage(turnId: String) = threadId?.let { client.usageLedger.take(it, turnId) }

    @Volatile var threadId: String? = null
        private set

    @Volatile var activeTurnId: String? = null
        private set
    private val routing = Any()
    @Volatile private var confirmation = CompletableDeferred(Unit)
    private val childThreadIds = mutableSetOf<String>()
    private val childThreadParents = mutableMapOf<String, String>()
    private val childTurnIds = mutableMapOf<String, String>()
    private val retired = mutableSetOf<Pair<String, String>>()

    private fun clearTurn() {
        activeTurnId?.let { retired.add(requireNotNull(threadId) to it) }
        childTurnIds.forEach { (id, turn) -> retired.add(id to turn) }
        childTurnIds.clear()
        childThreadIds.clear()
        childThreadParents.clear()
        activeTurnId = null
    }

    internal fun isRelatedThread(id: String): Boolean = synchronized(routing) {
        id == threadId || id in childThreadIds
    }

    private fun registerChildThread(id: String, parentId: String?) {
        if (activeTurnId == null || id == threadId || id.isBlank() || id.any(Char::isWhitespace) ||
            parentId.isNullOrBlank() || id == parentId || id in childThreadParents) return
        childThreadParents[id] = parentId
        var changed: Boolean
        do {
            changed = false
            childThreadParents.forEach { (child, parent) ->
                if (parent == threadId || parent in childThreadIds) changed = childThreadIds.add(child) || changed
            }
        } while (changed)
    }

    internal fun ownsTurn(id: String, turn: String?): Boolean = synchronized(routing) {
        isRelatedThread(id) && ownsCodexTurn(threadId, activeTurnId, childTurnIds, id, turn)
    }

    private fun observeChildThreads(sender: String, item: JsonObject) {
        // v2 可能只在父线程上报活动项，不单独通知子线程 thread/started。
        if (item.routeId("type") == "subAgentActivity") {
            if (item.routeId("kind") == "started" || (team && item.routeId("kind") == "interacted")) {
                registerChildThread(item.routeId("agentThreadId") ?: return, sender)
            }
            return
        }
        if (item.routeId("type") != "collabAgentToolCall" || item.routeId("tool") != "spawnAgent" ||
            item.routeId("senderThreadId") != sender || item.routeId("status") !in setOf("inProgress", "completed")) return
        val receiver = (item["receiverThreadIds"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return
        if (receiver.isString) registerChildThread(receiver.content, sender)
    }

    /** 初始化 app-server 并建立线程。幂等。 */
    suspend fun start(): String {
        threadId?.let { return it }
        client.initialize()
        val isDeepSeek = model?.contains("deepseek", ignoreCase = true) == true
        val overrides = if (isDeepSeek || team) buildJsonObject {
            if (isDeepSeek) deepSeekConfig().forEach { (name, value) -> put(name, value) }
            if (team) put("features.multi_agent_v2.multi_agent_mode_hint_text", TEAM_INSTRUCTIONS)
        } else null
        fun params(id: String?) = buildJsonObject {
            overrides?.let { put("config", it) }
            baseInstructions?.let { put("baseInstructions", it) }
            // 恢复线程不提供 rawResponseItem，协作正文由公开的定向消息与实际交互配对。
            put("developerInstructions", if (team && id != null) CODEX_DEVELOPER_INSTRUCTIONS + "\n" + TEAM_RESUME_INSTRUCTIONS
                else CODEX_DEVELOPER_INSTRUCTIONS)
            cwd?.let { put("cwd", it) }
            model?.let { put("model", it) }
            // 只有 thread/start 接受 dynamicTools；旧线程的工具集合由 Codex rollout 固定。
            if (id == null) {
                // 第三方 Responses 过滤层只保留 custom/function；宿主 browser 与插件都属于这两类。
                if (team) put("experimentalRawEvents", true)
                put("dynamicTools", client.dynamicTools.specs)
            }
            put("approvalPolicy", approvalPolicy)
            put("approvalsReviewer", reviewer)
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
    suspend fun startTurn(
        text: String, images: List<AgentImage> = emptyList(), fast: Boolean = false,
        hasAttachments: Boolean = images.isNotEmpty()
    ): String {
        val tid = start()
        val command = if (hasAttachments) "" else text.takeWhile { !it.isWhitespace() }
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
            if (imageInput != false) images.forEach { add(codexImageInput(it)) }
        }
        val params = buildJsonObject {
            put("threadId", tid)
            put("input", input)
            cwd?.let { put("cwd", it) }
            put("approvalPolicy", approvalPolicy)
            put("approvalsReviewer", reviewer)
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
        val gate = synchronized(routing) {
            check(confirmation.isCompleted) { "已有 turn/start 请求等待确认" }
            clearTurn()
            CompletableDeferred<Unit>().also { confirmation = it }
        }
        try {
            val result = if (command == "/review") {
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
            val turnId = (result["turn"] as? JsonObject)?.routeId("id")
                ?: throw CodexException(message = "turn/start 未返回有效 turn.id")
            synchronized(routing) {
                check((tid to turnId) !in retired) { "Codex 返回已失效的 turn.id" }
                activeTurnId = turnId
            }
            if (command != "/review") planMode = command == "/plan"
            historyFallback = null
            FileLogger.i(TAG, "turn 已开始 turnId=$turnId")
            return turnId
        } finally {
            gate.complete(Unit)
        }
    }

    internal var goalResult = ""
        private set
    @Volatile
    private var planMode = false
    internal val isPlanMode: Boolean get() = planMode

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
    suspend fun steer(
        text: String,
        turnId: String = checkNotNull(activeTurnId),
        messageId: String? = null,
        images: List<AgentImage> = emptyList()
    ) {
        val tid = checkNotNull(threadId)
        check(activeTurnId == turnId)
        require(text.isNotBlank() || images.isNotEmpty())
        require(images.isEmpty() || imageInput != false)
        val response = client.request(
            CodexMethods.TURN_STEER,
            buildJsonObject {
                put("threadId", tid)
                put("expectedTurnId", turnId)
                messageId?.let { put("clientUserMessageId", it) }
                put("input", buildJsonArray {
                    if (text.isNotBlank()) add(buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    })
                    images.forEach { add(codexImageInput(it)) }
                })
            },
            closeOnFailure = false
        )
        check(response["turnId"] == JsonPrimitive(turnId))
    }

    internal fun respond(request: CodexServerRequest, result: JsonObject) =
        client.respondToServerRequest(request.id, result)

    fun respondBrowser(requestId: String, success: Boolean, text: String, imageDataUrl: String?) {
        client.respondTool(requestId, CodexBrowserTool.result(success, text, imageDataUrl))
    }

    fun respondRoot(requestId: String, success: Boolean, text: String) {
        client.respondTool(requestId, CodexRootTool.result(success, text))
    }

    fun respondPlugin(requestId: String, success: Boolean, text: String, imageDataUrl: String?) {
        client.respondTool(requestId, CodexBrowserTool.result(success, text, imageDataUrl))
    }

    fun respondMcp(requestId: String, result: JsonObject) = client.respondTool(requestId, result)

    internal fun respondWorkspaceRead(requestId: String, text: String) =
        client.respondTool(requestId, CodexBrowserTool.result(true, text))

    internal fun respondToolFailure(requestId: String, message: String) =
        client.respondTool(requestId, CodexBrowserTool.result(false, message))

    internal fun bindToolRequest(requestId: String, job: kotlinx.coroutines.Job): Boolean =
        client.bindToolRequest(requestId, job)

    private fun requestOwner(event: CodexEvent): Pair<String, String?>? = when (event) {
        is CodexEvent.BrowserCall -> event.threadId to event.turnId
        is CodexEvent.RootCall -> event.threadId to event.turnId
        is CodexEvent.WorkspaceRead -> event.threadId to event.turnId
        is CodexEvent.PluginCall -> event.threadId to event.turnId
        is CodexEvent.McpCall -> event.threadId to event.turnId
        is CodexEvent.ApprovalRequested -> with(event.request.params) {
            routeId("threadId").orEmpty() to routeId("turnId")
        }
        else -> null
    }

    private fun reject(event: CodexEvent) {
        if (event is CodexEvent.RootCall) {
            respondRoot(event.requestId, false, "Root 工具调用已失效")
            return
        }
        val requestId = when (event) {
            is CodexEvent.ApprovalRequested -> {
                respond(event.request, event.request.declined())
                return
            }
            is CodexEvent.BrowserCall -> event.requestId
            is CodexEvent.WorkspaceRead -> event.requestId
            is CodexEvent.PluginCall -> event.requestId
            is CodexEvent.McpCall -> event.requestId
            else -> return
        }
        client.respondTool(requestId, CodexBrowserTool.result(false, "请求不属于当前回合", null))
    }

    // 读取通知不能等待 RPC 响应，否则密集输出可能堵住读取响应的同一客户端。
    fun events(): Flow<CodexEvent> = flow {
        coroutineScope {
            val queue = Channel<Pair<CompletableDeferred<Unit>, CodexEvent>>(
                Channel.UNLIMITED, onUndeliveredElement = { reject(it.second) }
            )
            val reader = launch(start = CoroutineStart.UNDISPATCHED) {
                client.events.collect { event ->
                    val gate = confirmation
                    val invalid = requestOwner(event)?.let { (id, turn) ->
                        id.isBlank() || turn.isNullOrBlank() || synchronized(routing) { (id to turn) in retired }
                    } == true
                    if (invalid) reject(event) else queue.send(gate to event)
                }
            }
            try {
                for ((gate, event) in queue) {
                    try {
                        gate.await()
                    } catch (error: Throwable) {
                        reject(event)
                        throw error
                    }
                    val accepted = synchronized(routing) { gate === confirmation && route(event) }
                    if (accepted) emit(event) else reject(event)
                }
            } finally {
                reader.cancel()
                queue.cancel()
            }
        }
    }

    private fun route(event: CodexEvent): Boolean =
        when (event) {
            is CodexEvent.ThreadStarted -> {
                registerChildThread(event.threadId, event.parentThreadId)
                isRelatedThread(event.threadId)
            }
            is CodexEvent.TurnStarted -> {
                val id = event.threadId
                val turn = event.turnId
                // turn/started 可能先于父线程确认；仅记录轮次，归属仍由 ownsTurn 单独校验。
                if (activeTurnId != null && id != threadId && id.isNotBlank() && id.none(Char::isWhitespace) &&
                    turn.isNotBlank() && turn.none(Char::isWhitespace) && (id to turn) !in retired) {
                    childTurnIds.put(id, turn)?.takeIf { it != turn }?.let { retired.add(id to it) }
                }
                ownsTurn(id, turn)
            }
            is CodexEvent.TokenUsageUpdated -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.AgentMessageDelta -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.ReasoningDelta -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.CommandOutputDelta -> ownsTurn(event.threadId, event.turnId)
            is CodexEvent.ItemStarted -> {
                ownsTurn(event.threadId, event.turnId).also { owned ->
                    if (owned) observeChildThreads(event.threadId, event.item)
                }
            }
            is CodexEvent.ItemCompleted -> {
                ownsTurn(event.threadId, event.turnId).also { owned ->
                    if (owned) observeChildThreads(event.threadId, event.item)
                }
            }
            is CodexEvent.Progress -> {
                val turn = event.params["turnId"]
                if (turn != null && turn != JsonNull) ownsTurn(event.threadId, event.params.routeId("turnId"))
                else if (event.method == CodexMethods.ERROR) event.threadId.isEmpty() || isRelatedThread(event.threadId)
                else event.method in setOf("thread/goal/updated", "thread/goal/cleared", "hook/started", "hook/completed") &&
                    isRelatedThread(event.threadId)
            }
            is CodexEvent.TurnCompleted -> {
                val accepted = ownsTurn(event.threadId, event.turnId)
                if (accepted || childTurnIds[event.threadId] == event.turnId) finish(event.threadId, event.turnId)
                accepted
            }
            is CodexEvent.TurnFailed -> {
                val accepted = ownsTurn(event.threadId, event.turnId) ||
                    (event.threadId.isEmpty() && event.turnId.isEmpty())
                if (accepted || childTurnIds[event.threadId] == event.turnId) finish(event.threadId, event.turnId)
                accepted
            }
            is CodexEvent.Notice -> true
            is CodexEvent.BrowserCall, is CodexEvent.RootCall, is CodexEvent.PluginCall, is CodexEvent.McpCall,
            is CodexEvent.WorkspaceRead, is CodexEvent.ApprovalRequested -> requireNotNull(requestOwner(event)).let { (id, turn) -> ownsTurn(id, turn) }
            is CodexEvent.LoginCompleted -> false
            is CodexEvent.AccountUpdated, is CodexEvent.RateLimitsUpdated -> false
        }

    internal fun retireTurn(expectedId: String) = synchronized(routing) {
        if (activeTurnId == expectedId) clearTurn()
    }

    private fun finish(id: String, turn: String) {
        if (id.isEmpty() || id == threadId) clearTurn()
        else {
            childTurnIds.remove(id)
            retired.add(id to turn)
        }
    }

    /** 只保留本线程的助手文本增量。 */
    fun agentTextDeltas(): Flow<String> = events()
        .filter { it is CodexEvent.AgentMessageDelta && it.threadId == threadId }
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
