package com.aicode.feature.agent.domain.codex

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.container.BuiltinCodex
import com.aicode.feature.agent.domain.container.ContainerProfile
import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal fun codexLaunchEnvironment(env: Map<String, String>, program: String): Map<String, String> {
    val name = env[CLI_USER_AGENT] ?: return env
    return env + (CLI_USER_AGENT to "$name/${BuiltinCodex.versionForProgram(program)} (AiCodeX)")
}

/**
 * Codex app-server 的 stdio 客户端。
 *
 * 在容器里拉起 `codex app-server --listen stdio://`，按 JSONL 读写 JSON-RPC 报文：
 * - 请求：带 id，等待配对响应；
 * - 通知：无 id，单向；
 * - 服务端请求（审批等）：带 id + method，客户端必须回响应，否则服务端会一直等。
 *
 * 与 MCP 的 [com.aicode.feature.agent.domain.mcp.StdioTransport] 同构，但协议不同：
 * Codex 的报文没有 `jsonrpc` 字段，且服务端会主动发请求。
 */
class CodexAppServerClient(
    private val engine: LinuxContainerEngine,
    private val projectPath: String?,
    private val programArgs: List<String> = listOf("app-server", "--listen", "stdio://"),
    private val extraEnv: Map<String, String> = emptyMap(),
    private val runtimeProfile: ContainerProfile = ContainerProfile.BUILTIN_ALPINE,
    private val json: Json = DEFAULT_JSON,
    pluginTools: List<JsonObject> = emptyList(),
    rootEnabled: Boolean = false
) {

    private companion object {
        const val TAG = "CodexAppServer"

        /** 单次请求等待响应的上限：首次启动可能要初始化运行时。 */
        const val REQUEST_TIMEOUT_MS = 120_000L
        const val TOOL_REQUEST_TIMEOUT_MS = 600_000L

        /** stdout 关闭后等进程退出的上限。 */
        const val EXIT_WAIT_MS = 2_000L

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        val DEFAULT_JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycle = Any()
    private var responsesFilter: CodexResponsesFilter? = null
    private val shutdown = CompletableDeferred<String>()
    @Volatile private var initialized = false
    @Volatile private var stderrHint: String? = null
    private val startMutex = Mutex()
    private val initializeMutex = Mutex()
    private val writeMutex = Mutex()
    private val idCounter = AtomicLong(0)

    /** 已发出、等待响应的请求：id → 待完成的响应。 */
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<CodexRpcResponse>>()

    /** 服务端请求（审批）的应答：id → 待完成的响应体。 */
    private val serverRequests = ConcurrentHashMap<JsonPrimitive, CompletableDeferred<JsonObject>>()
    internal val dynamicTools = CodexDynamicTools(pluginTools, rootEnabled, workspaceBound = !projectPath.isNullOrBlank())
    suspend fun loadMcpDynamicTools() {
        val seen = mutableSetOf<String>()
        var cursor: String? = null
        var pages = 0
        try {
            do {
                if (++pages > 32) error("MCP 工具分页超过上限")
                val page = withTimeoutOrNull(15_000L) {
                    request(CodexMethods.MCP_STATUS_LIST, buildJsonObject {
                        put("detail", "full")
                        put("limit", 100)
                        cursor?.let { put("cursor", it) }
                    }, closeOnFailure = false)
                } ?: error("MCP tool discovery timed out")
                if ("data" !in page || page["data"] !is JsonArray) error("MCP 工具清单格式错误")
                dynamicTools.addMcpServers(page)
                cursor = (page["nextCursor"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                if (cursor != null && !seen.add(cursor!!)) error("MCP 工具分页游标重复")
            } while (cursor != null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FileLogger.w(TAG, "MCP 工具清单读取失败: ${e.javaClass.simpleName}")
            dynamicTools.clearMcp()
        }
    }
    private val toolRequests = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()

    internal val usageLedger = CodexUsageLedger()
    private val _events = MutableSharedFlow<CodexEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<CodexEvent> = _events.asSharedFlow()

    private val providerIdleMs = providerIdleMillis(programArgs)
    internal val turnIdleMs = maxOf(180_000L, providerIdleMs * 2 + 30_000L)
    @Volatile private var process: Process? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var closed = false

    internal fun runningIn(profile: ContainerProfile): Boolean =
        runtimeProfile == profile && !closed && process?.isAlive == true
    @Volatile private var started = false

    /** 启动子进程并挂上读循环。幂等。 */
    suspend fun start() = startMutex.withLock {
        if (closed) throw CodexException(message = "Codex 客户端已关闭")
        if (started) return@withLock
        val program = engine.prepareCodex(runtimeProfile)
        FileLogger.i(TAG, "启动 codex app-server: $program")
        val p = try {
            val (args, env) = extraEnv["AICODE_CODEX_FILTER_BASE"]?.let { base ->
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    synchronized(lifecycle) {
                        check(!closed)
                        val filter = CodexResponsesFilter(base, extraEnv.getValue(ENV_KEY), providerIdleMs) {
                            FileLogger.i(TAG, it)
                        }
                        responsesFilter = filter
                        filter.start(programArgs, extraEnv)
                    }
                }
            } ?: (programArgs to extraEnv)
            engine.startStdioProcess(program, args, projectPath, codexLaunchEnvironment(env, program), runtimeProfile)
        } catch (e: Exception) {
            runCatching { responsesFilter?.close() }
            if (e is CancellationException) throw e
            throw CodexException(message = "启动 codex 子进程失败: ${e.message}", cause = e)
        }
        try {
            currentCoroutineContext().ensureActive()
            synchronized(lifecycle) {
                if (closed) throw CodexException(message = "Codex 客户端已关闭")
                writer = p.outputStream.bufferedWriter()
                process = p
                started = true
            }
        } catch (e: Throwable) {
            runCatching { responsesFilter?.close() }
            dispose(p)
            throw e
        }
        scope.launch { drainStderr(p) }
        scope.launch { readLoop(p) }
        scope.launch {
            val code = runCatching { p.waitFor() }.getOrNull() ?: return@launch
            // 子进程可能继承管道，父进程退出后 stdout 仍没有 EOF。
            delay(EXIT_WAIT_MS)
            terminate(exitReason(code))
        }
        Unit
    }

    internal suspend fun initialize() = initializeMutex.withLock {
        if (initialized) return@withLock
        start()
        // initialize：客户端信息 + 能力
        request(
            CodexMethods.INITIALIZE,
            buildJsonObject {
                put("capabilities", buildJsonObject { put("experimentalApi", true) })
                put(
                    "clientInfo",
                    buildJsonObject {
                        put("name", "aicodex")
                        put("version", "1.0.0")
                    }
                )
            }
        )
        notify(CodexMethods.INITIALIZED, buildJsonObject {})
        initialized = true
    }

    /** 发送请求并等待响应；返回 result（无 result 时返回空对象）。 */
    suspend fun request(method: String, params: JsonObject? = null, closeOnFailure: Boolean = true): JsonObject {
        start()
        val id = idCounter.incrementAndGet()
        val payload = CodexRpcRequest(id = id, method = method, params = params)
        val deferred = CompletableDeferred<CodexRpcResponse>()
        synchronized(lifecycle) {
            if (closed) throw CodexException(message = "Codex 客户端已关闭")
            pending[id] = deferred
        }
        try {
            val query = method == CodexMethods.MODEL_LIST || method == CodexMethods.MCP_STATUS_LIST ||
                method == "thread/read" || method == "thread/turns/list" ||
                method == "thread/backgroundTerminals/list" || method == "fuzzyFileSearch"
            val response = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                writeLine(json.encodeToString(CodexRpcRequest.serializer(), payload), query)
                deferred.await()
            } ?: run {
                val reason = "请求 $method 超时（${REQUEST_TIMEOUT_MS}ms）"
                if (closeOnFailure && !query) terminate(reason)
                throw CodexException(message = reason)
            }
            response.error?.let {
                if (closeOnFailure && method == CodexMethods.TURN_INTERRUPT) close()
                throw CodexException(rpcCode = it.code, message = "$method 返回错误 [${it.code}] ${it.message}")
            }
            return response.result ?: JsonObject(emptyMap())
        } catch (e: CancellationException) {
            if (closeOnFailure && (method == CodexMethods.TURN_START || method == CodexMethods.TURN_INTERRUPT)) close()
            throw e
        } finally {
            pending.remove(id, deferred)
        }
    }

    /** 发送通知（无响应）。 */
    suspend fun notify(method: String, params: JsonObject? = null) {
        start()
        val payload = CodexRpcNotification(method = method, params = params)
        FileLogger.d(TAG, "→ notify $method")
        writeLine(json.encodeToString(CodexRpcNotification.serializer(), payload))
    }

    /**
     * 应答服务端请求（审批等）。[result] 为响应体，例如
     * `{"decision":"approved"}` 或 `{"decision":"denied"}`。
     */
    fun respondToServerRequest(id: JsonElement, result: JsonObject) {
        val key = id as? JsonPrimitive ?: return
        val deferred = serverRequests.remove(key)
        if (deferred == null) {
            FileLogger.w(TAG, "应答未知的服务端请求 id=$id")
            return
        }
        deferred.complete(result)
    }

    /** 关闭：结束进程、让所有在途请求以异常收尾。 */
    fun close() = terminate("Codex 客户端已关闭")

    private fun terminate(reason: String) {
        val p = synchronized(lifecycle) {
            if (closed) return
            closed = true
            writer = null
            process.also { process = null }
        }
        shutdown.complete(reason)
        failAllPending(reason)
        scope.cancel()
        p?.let { dispose(it) }
        responsesFilter?.let { filter ->
            CoroutineScope(Dispatchers.IO).launch { runCatching { filter.close() } }
        }
        val failure = CodexEvent.TurnFailed("", "", reason)
        if (!_events.tryEmit(failure)) {
            CoroutineScope(Dispatchers.IO).launch { _events.emit(failure) }
        }
        FileLogger.i(TAG, reason)
    }

    private fun dispose(p: Process) {
        // 不在调用线程 close BufferedWriter，flush 可能正阻塞在已满的管道上。
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { p.destroy() }
            runCatching { if (!p.waitFor(EXIT_WAIT_MS, TimeUnit.MILLISECONDS)) p.destroyForcibly() }
            runCatching { p.outputStream.close() }
            runCatching { p.inputStream.close() }
            runCatching { p.errorStream.close() }
        }
    }

    private suspend fun writeLine(line: String, query: Boolean = false) {
        val sent = CompletableDeferred<Unit>()
        val writing = scope.launch {
            try {
                writeMutex.withLock {
                    val w = writer ?: throw CodexException(message = "Codex 客户端已关闭")
                    w.write(line)
                    w.newLine()
                    w.flush()
                }
                sent.complete(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sent.completeExceptionally(CodexException(message = "写入 stdin 失败", cause = e))
                terminate("写入 stdin 失败")
            }
        }
        writing.invokeOnCompletion {
            sent.completeExceptionally(CodexException(message = "Codex 客户端已关闭"))
        }
        try {
            val result = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                select<Unit> {
                    sent.onAwait { Unit }
                    shutdown.onAwait { throw CodexException(message = it) }
                }
            }
            if (result == null) {
                terminate("写入 stdin 超时")
                throw CodexException(message = "写入 stdin 超时")
            }
        } catch (e: CancellationException) {
            // 取消只读查询时丢弃排队中的写入；已开始的整行仍由独立写协程写完。
            if (query) writing.cancel() else if (!sent.isCompleted) close()
            throw e
        }
    }

    internal fun respondTool(requestId: String, result: JsonObject) {
        toolRequests[requestId]?.complete(result)
    }

    internal fun bindToolRequest(requestId: String, job: kotlinx.coroutines.Job): Boolean {
        val deferred = toolRequests[requestId] ?: return false
        deferred.invokeOnCompletion { if (deferred.isCancelled) job.cancel(CancellationException("Codex tool request expired")) }
        return deferred.isActive
    }

    private suspend fun handleToolCall(id: JsonPrimitive, params: JsonObject?) {
        val call = params?.let { dynamicTools.parse(id.content, it) }
        val deferred = CompletableDeferred<JsonObject>()
        val result = when {
            call == null -> CodexBrowserTool.result(false, "Unsupported tool or invalid tool arguments")
            toolRequests.putIfAbsent(id.content, deferred) != null -> CodexBrowserTool.result(false, "Duplicate request id")
            else -> try {
                withTimeoutOrNull(TOOL_REQUEST_TIMEOUT_MS) {
                    _events.emit(call)
                    deferred.await()
                } ?: run {
                    deferred.cancel(CancellationException("Codex tool request timed out"))
                    CodexBrowserTool.result(false, "Tool request timed out")
                }
            } finally {
                toolRequests.remove(id.content, deferred)
            }
        }
        runCatching {
            writeLine(buildJsonObject {
                put("id", id)
                put("result", result)
            }.toString())
        }.onFailure { FileLogger.w(TAG, "浏览器工具应答失败: ${it.message}") }
    }

    /** 逐行读 stdout，分别路由响应、工具调用、审批与通知。 */
    private suspend fun readLoop(p: Process) {
        try {
            val reader = p.inputStream.bufferedReader()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val obj = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull()
                if (obj == null) {
                    FileLogger.i(TAG, "跳过非 JSON 行")
                    continue
                }
                val rpcId = obj["id"] as? JsonPrimitive
                val id = rpcId?.longOrNull
                val method = (obj["method"] as? JsonPrimitive)?.content

                when {
                    // 响应：有 id、无 method
                    rpcId != null && method == null && id != null -> {
                        val resp = runCatching {
                            json.decodeFromJsonElement(CodexRpcResponse.serializer(), obj)
                        }.getOrNull()
                        val deferred = pending.remove(id)
                        if (deferred == null) {
                            FileLogger.w(TAG, "收到无匹配请求的响应 id=$id")
                        } else {
                            if (resp == null) deferred.completeExceptionally(CodexException(message = "Codex 响应格式错误"))
                            else deferred.complete(resp)
                        }
                    }
                    method == CodexMethods.TOOL_CALL -> {
                        if (rpcId != null && (rpcId.isString || id != null)) {
                            scope.launch { handleToolCall(rpcId, obj["params"] as? JsonObject) }
                        }
                    }
                    // 服务端请求：有 id、有 method
                    rpcId != null && (rpcId.isString || id != null) && method != null -> {
                        val params = obj["params"] as? JsonObject ?: JsonObject(emptyMap())
                        val request = CodexServerRequest(id = rpcId, method = method, params = params)
                        FileLogger.i(TAG, "← 服务端请求 $method id=$rpcId")
                        val deferred = CompletableDeferred<JsonObject>()
                        synchronized(lifecycle) {
                            if (closed) return
                            serverRequests[rpcId] = deferred
                        }
                        publish(CodexEvent.ApprovalRequested(request))
                        // 等客户端应答后写回响应
                        scope.launch {
                            val result = try {
                                withTimeoutOrNull(REQUEST_TIMEOUT_MS) { deferred.await() }
                            } finally {
                                serverRequests.remove(rpcId, deferred)
                            } ?: request.declined()
                            runCatching {
                                writeLine(
                                    json.encodeToString(
                                        JsonObject.serializer(),
                                        buildJsonObject {
                                            put("id", rpcId)
                                            put("result", result)
                                        }
                                    )
                                )
                            }
                        }
                    }
                    // 通知：无 id、有 method
                    method != null -> {
                        val params = obj["params"] as? JsonObject ?: JsonObject(emptyMap())
                        handleNotification(method, params)
                    }
                    else -> FileLogger.d(TAG, "忽略无法识别的报文")
                }
            }
        } catch (e: Exception) {
            FileLogger.w(TAG, "stdout 读循环异常结束: ${e.message}")
        } finally {
            if (!closed) {
                val code = runCatching {
                    if (p.waitFor(250, TimeUnit.MILLISECONDS)) p.exitValue() else null
                }.getOrNull()
                terminate(exitReason(code))
            }
        }
    }

    private suspend fun publish(event: CodexEvent) {
        if (withTimeoutOrNull(EXIT_WAIT_MS) { _events.emit(event) } == null) {
            terminate("Codex 事件队列已满")
        }
    }

    @Volatile internal var processNotification: ((String, JsonObject) -> Unit)? = null
    internal val disconnected: kotlinx.coroutines.Deferred<String> get() = shutdown

    private val teamAssignments = TeamAssignments()

    private suspend fun handleNotification(method: String, params: JsonObject) {
        if (method == "process/outputDelta" || method == "process/exited") {
            processNotification?.invoke(method, params)
            return
        }
        val threadId = (params["threadId"] as? JsonPrimitive)?.content
            ?: (params["thread"] as? JsonObject)?.get("id")?.let { (it as? JsonPrimitive)?.content }
            ?: ""
        when (method) {
            "rawResponseItem/completed" -> teamAssignments.capture(threadId, params)
            "turn/plan/updated", "turn/diff/updated", "item/plan/delta", "item/fileChange/outputDelta",
            "item/commandExecution/terminalInteraction", "thread/goal/updated", "thread/goal/cleared", "hook/started", "hook/completed", "model/rerouted" ->
                publish(CodexEvent.Progress(threadId, method, params))
            CodexMethods.THREAD_STARTED -> {
                val thread = params["thread"] as? JsonObject
                val id = (thread?.get("id") as? JsonPrimitive)?.content ?: threadId
                val parent = (thread?.get("parentThreadId") as? JsonPrimitive)?.contentOrNull
                publish(CodexEvent.ThreadStarted(id, parent))
            }
            CodexMethods.TURN_STARTED -> {
                val turnId = (params["turn"] as? JsonObject)?.get("id")?.let { (it as? JsonPrimitive)?.content } ?: ""
                publish(CodexEvent.TurnStarted(threadId, turnId))
            }
            CodexMethods.TOKEN_USAGE_UPDATED -> {
                parseTokenUsage(params)?.let {
                    usageLedger.update(it)
                    publish(it)
                }
            }
            CodexMethods.ITEM_AGENT_MESSAGE_DELTA -> {
                val itemId = (params["itemId"] as? JsonPrimitive)?.content ?: ""
                val delta = (params["delta"] as? JsonPrimitive)?.content ?: ""
                if (delta.isNotEmpty()) publish(CodexEvent.AgentMessageDelta(threadId, itemId, delta, (params["turnId"] as? JsonPrimitive)?.content))
            }
            "item/reasoning/textDelta" -> {
                // 原始推理只用于刷新回合活动时间，不进入聊天或日志。
                if (threadId.isNotBlank() && !(params["delta"] as? JsonPrimitive)?.content.isNullOrEmpty()) {
                    publish(CodexEvent.Progress(threadId, method, buildJsonObject {
                        params["turnId"]?.let { put("turnId", it) }
                    }))
                }
            }
            CodexMethods.SUMMARY_DELTA, CodexMethods.SUMMARY_PART -> {
                parseSummaryEvent(method, threadId, params)?.let { event ->
                    publish(event.copy(turnId = (params["turnId"] as? JsonPrimitive)?.content))
                }
            }
            CodexMethods.ITEM_COMMAND_OUTPUT_DELTA -> {
                val itemId = (params["itemId"] as? JsonPrimitive)?.content ?: ""
                val delta = (params["delta"] as? JsonPrimitive)?.content ?: ""
                if (delta.isNotEmpty()) publish(CodexEvent.CommandOutputDelta(threadId, itemId, delta, (params["turnId"] as? JsonPrimitive)?.content))
            }
            "item/fileChange/patchUpdated" -> {
                val itemId = (params["itemId"] as? JsonPrimitive)?.content.orEmpty()
                if (itemId.isNotBlank()) publish(CodexEvent.Progress(threadId, method, fileChangePatchItem(params, itemId)))
            }
            CodexMethods.ITEM_STARTED -> {
                val item = params["item"] as? JsonObject ?: JsonObject(emptyMap())
                val turn = (params["turnId"] as? JsonPrimitive)?.contentOrNull
                publish(CodexEvent.ItemStarted(threadId, teamAssignments.attach(threadId, turn, item), turn))
            }
            CodexMethods.ITEM_COMPLETED -> {
                val item = params["item"] as? JsonObject ?: JsonObject(emptyMap())
                val turn = (params["turnId"] as? JsonPrimitive)?.contentOrNull
                publish(CodexEvent.ItemCompleted(threadId, teamAssignments.attach(threadId, turn, item, completed = true), turn))
            }
            CodexMethods.TURN_COMPLETED -> {
                val turn = params["turn"] as? JsonObject
                val turnId = (turn?.get("id") as? JsonPrimitive)?.content ?: ""
                teamAssignments.finish(threadId, turnId)
                val status = (turn?.get("status") as? JsonPrimitive)?.content ?: "unknown"
                if (status != "completed") {
                    val message = (turn?.get("error") as? JsonObject)?.get("message")?.let { (it as? JsonPrimitive)?.content }
                        ?: "turn: $status"
                    publish(CodexEvent.TurnFailed(threadId, turnId, message, status == "interrupted"))
                } else {
                    publish(CodexEvent.TurnCompleted(threadId, turnId, status, turn))
                }
            }
            CodexMethods.ERROR -> {
                val message = ((params["error"] as? JsonObject)?.get("message") as? JsonPrimitive)?.content
                    ?: (params["message"] as? JsonPrimitive)?.content ?: "error"
                val turnId = (params["turnId"] as? JsonPrimitive)?.content.orEmpty()
                if ((params["willRetry"] as? JsonPrimitive)?.content == "false" && threadId.isNotBlank() && turnId.isNotBlank()) {
                    publish(CodexEvent.TurnFailed(threadId, turnId, message))
                } else {
                    publish(CodexEvent.Notice(message))
                }
            }
            CodexMethods.WARNING, CodexMethods.CONFIG_WARNING -> {
                val message = (params["message"] as? JsonPrimitive)?.content
                    ?: (params["summary"] as? JsonPrimitive)?.content
                    ?: method
                publish(CodexEvent.Notice(message))
            }
            CodexMethods.ACCOUNT_LOGIN_COMPLETED -> {
                val loginId = (params["loginId"] as? JsonPrimitive)?.content
                val success = (params["success"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
                val error = (params["error"] as? JsonPrimitive)?.content
                publish(CodexEvent.LoginCompleted(loginId, success, error))
            }
            "account/rateLimits/updated" -> publish(CodexEvent.RateLimitsUpdated(params))
            CodexMethods.ACCOUNT_UPDATED -> {
                val account = params["account"] as? JsonObject
                publish(CodexEvent.AccountUpdated(account))
            }
            else -> if (method.contains("mcp", ignoreCase = true)) {
                publish(CodexEvent.Progress(threadId, method, params))
            } else {
                FileLogger.d(TAG, "← 通知 $method")
            }
        }
    }

    private fun drainStderr(p: Process) {
        runCatching {
            p.errorStream.reader().use { reader ->
                val chunk = CharArray(2048)
                var tail = ""
                while (true) {
                    val count = reader.read(chunk)
                    if (count < 0) break
                    val text = tail + String(chunk, 0, count).lowercase()
                    stderrHint = listOf("permission denied", "not found", "out of memory",
                        "no space left", "panicked", "invalid argument", "unsupported")
                        .firstOrNull { it in text } ?: stderrHint
                    tail = text.takeLast(32)
                }
            }
        }.onFailure { if (!closed) terminate("Codex stderr 读取失败") }
    }

    private fun exitReason(code: Int?) = buildString {
        append("app-server stdout 已关闭")
        code?.let { append(" exitCode=$it") }
        stderrHint?.let { append(" stderr=$it") }
    }

    private fun failAllPending(reason: String) {
        toolRequests.values.forEach { it.cancel() }
        toolRequests.clear()
        pending.keys.toList().forEach { id ->
            pending.remove(id)?.completeExceptionally(CodexException(message = reason))
        }
        serverRequests.keys.toList().forEach { id ->
            serverRequests.remove(id)?.cancel()
        }
    }
}

internal fun fileChangePatchItem(params: JsonObject, itemId: String): JsonObject = buildJsonObject {
    put("type", "fileChange")
    put("id", itemId)
    params["turnId"]?.let { put("turnId", it) }
    params["changes"]?.let { put("changes", it) }
}
