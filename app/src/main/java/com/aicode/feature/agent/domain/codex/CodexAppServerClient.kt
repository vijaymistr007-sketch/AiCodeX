package com.aicode.feature.agent.domain.codex

import com.aicode.core.util.FileLogger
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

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
    pluginTools: List<JsonObject> = emptyList()
) {

    private companion object {
        const val TAG = "CodexAppServer"

        /** 单次请求等待响应的上限：首次启动可能要初始化运行时。 */
        const val REQUEST_TIMEOUT_MS = 120_000L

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
    private val startMutex = Mutex()
    private val writeMutex = Mutex()
    private val idCounter = AtomicLong(0)

    /** 已发出、等待响应的请求：id → 待完成的响应。 */
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<CodexRpcResponse>>()

    /** 服务端请求（审批）的应答：id → 待完成的响应体。 */
    private val serverRequests = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    internal val dynamicTools = CodexDynamicTools(pluginTools)
    private val toolRequests = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()

    internal val usageLedger = CodexUsageLedger()
    private val _events = MutableSharedFlow<CodexEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<CodexEvent> = _events.asSharedFlow()

    @Volatile private var process: Process? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var closed = false

    internal fun runningIn(profile: ContainerProfile): Boolean =
        runtimeProfile == profile && !closed && process?.isAlive == true
    @Volatile private var started = false

    /** 启动子进程并挂上读循环。幂等。 */
    suspend fun start() = startMutex.withLock {
        if (started) return@withLock
        if (closed) throw CodexException(message = "Codex 客户端已关闭")
        val program = engine.prepareCodex(runtimeProfile)
        FileLogger.i(TAG, "启动 codex app-server: $program")
        val p = try {
            engine.startStdioProcess(program, programArgs, projectPath, extraEnv, runtimeProfile)
        } catch (e: Exception) {
            throw CodexException(message = "启动 codex 子进程失败: ${e.message}", cause = e)
        }
        process = p
        writer = p.outputStream.bufferedWriter()
        started = true
        scope.launch { readLoop(p) }
        scope.launch { drainStderr(p) }
    }

    /** 发送请求并等待响应；返回 result（无 result 时返回空对象）。 */
    suspend fun request(method: String, params: JsonObject? = null): JsonObject {
        start()
        val id = idCounter.incrementAndGet()
        val payload = CodexRpcRequest(id = id, method = method, params = params)
        val deferred = CompletableDeferred<CodexRpcResponse>()
        pending[id] = deferred
        FileLogger.d(TAG, "→ $method id=$id")

        try {
            writeLine(json.encodeToString(CodexRpcRequest.serializer(), payload))
        } catch (e: Exception) {
            pending.remove(id)
            throw CodexException(message = "写入 stdin 失败: ${e.message}", cause = e)
        }

        val response = withTimeoutOrNull(REQUEST_TIMEOUT_MS) { deferred.await() }
        if (response == null) {
            pending.remove(id)
            throw CodexException(message = "请求 $method 超时（${REQUEST_TIMEOUT_MS}ms）")
        }
        response.error?.let {
            throw CodexException(rpcCode = it.code, message = "$method 返回错误 [${it.code}] ${it.message}")
        }
        return response.result ?: JsonObject(emptyMap())
    }

    /** 发送通知（无响应）。 */
    suspend fun notify(method: String, params: JsonObject? = null) {
        start()
        val payload = CodexRpcNotification(method = method, params = params)
        FileLogger.d(TAG, "→ notify $method")
        runCatching { writeLine(json.encodeToString(CodexRpcNotification.serializer(), payload)) }
            .onFailure { FileLogger.w(TAG, "发送通知 $method 失败: ${it.message}") }
    }

    /**
     * 应答服务端请求（审批等）。[result] 为响应体，例如
     * `{"decision":"approved"}` 或 `{"decision":"denied"}`。
     */
    fun respondToServerRequest(id: Long, result: JsonObject) {
        val deferred = serverRequests.remove(id)
        if (deferred == null) {
            FileLogger.w(TAG, "应答未知的服务端请求 id=$id")
            return
        }
        deferred.complete(result)
    }

    /** 关闭：结束进程、让所有在途请求以异常收尾。 */
    fun close() {
        if (closed) return
        closed = true
        FileLogger.i(TAG, "关闭 Codex app-server 客户端")
        scope.cancel()
        runCatching { writer?.close() }
        runCatching { process?.destroy() }
        writer = null
        process = null
        failAllPending("客户端已关闭")
    }

    private suspend fun writeLine(line: String) = writeMutex.withLock {
        val w = writer ?: throw CodexException(message = "Codex 客户端未启动")
        withContext(Dispatchers.IO) {
            w.write(line)
            w.write("\n")
            w.flush()
        }
    }

    internal fun respondTool(requestId: String, result: JsonObject) {
        toolRequests[requestId]?.complete(result)
    }

    private suspend fun handleToolCall(id: JsonPrimitive, params: JsonObject?) {
        val call = params?.let { dynamicTools.parse(id.content, it) }
        val deferred = CompletableDeferred<JsonObject>()
        val result = when {
            call == null -> CodexBrowserTool.result(false, "Unsupported tool or invalid tool arguments")
            toolRequests.putIfAbsent(id.content, deferred) != null -> CodexBrowserTool.result(false, "Duplicate request id")
            else -> try {
                withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                    _events.emit(call)
                    deferred.await()
                } ?: CodexBrowserTool.result(false, "Tool request timed out")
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
    private fun readLoop(p: Process) {
        val reader = p.inputStream.bufferedReader()
        try {
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val obj = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull()
                if (obj == null) {
                    FileLogger.i(TAG, "跳过非 JSON 行: $line")
                    continue
                }
                val rpcId = obj["id"] as? JsonPrimitive
                val id = rpcId?.content?.toLongOrNull()
                val method = (obj["method"] as? JsonPrimitive)?.content

                when {
                    // 响应：有 id、无 method
                    id != null && method == null -> {
                        val resp = runCatching {
                            json.decodeFromJsonElement(CodexRpcResponse.serializer(), obj)
                        }.getOrNull()
                        val deferred = pending.remove(id)
                        if (deferred == null) {
                            FileLogger.w(TAG, "收到无匹配请求的响应 id=$id")
                        } else {
                            deferred.complete(resp ?: CodexRpcResponse(id = id))
                        }
                    }
                    method == CodexMethods.TOOL_CALL -> {
                        if (rpcId != null && (rpcId.isString || id != null)) {
                            scope.launch { handleToolCall(rpcId, obj["params"] as? JsonObject) }
                        }
                    }
                    // 服务端请求：有 id、有 method
                    id != null && method != null -> {
                        val params = obj["params"] as? JsonObject ?: JsonObject(emptyMap())
                        val request = CodexServerRequest(id = id, method = method, params = params)
                        FileLogger.i(TAG, "← 服务端请求 $method id=$id")
                        val deferred = CompletableDeferred<JsonObject>()
                        serverRequests[id] = deferred
                        _events.tryEmit(CodexEvent.ApprovalRequested(request))
                        // 等客户端应答后写回响应
                        scope.launch {
                            val result = withTimeoutOrNull(REQUEST_TIMEOUT_MS) { deferred.await() }
                                ?: buildJsonObject { put("decision", "denied") }
                            runCatching {
                                writeLine(
                                    json.encodeToString(
                                        JsonObject.serializer(),
                                        buildJsonObject {
                                            put("id", id)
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
                    else -> FileLogger.d(TAG, "忽略无法识别的报文: $line")
                }
            }
        } catch (e: Exception) {
            FileLogger.w(TAG, "stdout 读循环异常结束: ${e.message}")
        } finally {
            FileLogger.i(TAG, "stdout 已结束（进程可能已退出）")
            _events.tryEmit(CodexEvent.TurnFailed("", "", "app-server stdout 已关闭"))
            close()
            logExitCode(p)
        }
    }

    private fun handleNotification(method: String, params: JsonObject) {
        val threadId = (params["threadId"] as? JsonPrimitive)?.content
            ?: (params["thread"] as? JsonObject)?.get("id")?.let { (it as? JsonPrimitive)?.content }
            ?: ""
        when (method) {
            CodexMethods.THREAD_STARTED -> {
                val id = (params["thread"] as? JsonObject)?.get("id")?.let { (it as? JsonPrimitive)?.content } ?: threadId
                _events.tryEmit(CodexEvent.ThreadStarted(id))
            }
            CodexMethods.TURN_STARTED -> {
                val turnId = (params["turn"] as? JsonObject)?.get("id")?.let { (it as? JsonPrimitive)?.content } ?: ""
                _events.tryEmit(CodexEvent.TurnStarted(threadId, turnId))
            }
            CodexMethods.TOKEN_USAGE_UPDATED -> {
                parseTokenUsage(params)?.let {
                    usageLedger.update(it)
                    _events.tryEmit(it)
                }
            }
            CodexMethods.ITEM_AGENT_MESSAGE_DELTA -> {
                val itemId = (params["itemId"] as? JsonPrimitive)?.content ?: ""
                val delta = (params["delta"] as? JsonPrimitive)?.content ?: ""
                if (delta.isNotEmpty()) _events.tryEmit(CodexEvent.AgentMessageDelta(threadId, itemId, delta))
            }
            CodexMethods.SUMMARY_DELTA, CodexMethods.SUMMARY_PART -> {
                parseSummaryEvent(method, threadId, params)?.let { _events.tryEmit(it) }
            }
            CodexMethods.ITEM_COMMAND_OUTPUT_DELTA -> {
                val itemId = (params["itemId"] as? JsonPrimitive)?.content ?: ""
                val delta = (params["delta"] as? JsonPrimitive)?.content ?: ""
                if (delta.isNotEmpty()) _events.tryEmit(CodexEvent.CommandOutputDelta(threadId, itemId, delta))
            }
            CodexMethods.ITEM_STARTED -> {
                val item = params["item"] as? JsonObject ?: JsonObject(emptyMap())
                _events.tryEmit(CodexEvent.ItemStarted(threadId, item))
            }
            CodexMethods.ITEM_COMPLETED -> {
                val item = params["item"] as? JsonObject ?: JsonObject(emptyMap())
                _events.tryEmit(CodexEvent.ItemCompleted(threadId, item))
            }
            CodexMethods.TURN_COMPLETED -> {
                val turn = params["turn"] as? JsonObject
                val turnId = (turn?.get("id") as? JsonPrimitive)?.content ?: ""
                val status = (turn?.get("status") as? JsonPrimitive)?.content ?: "unknown"
                if (status != "completed") {
                    val message = (turn?.get("error") as? JsonObject)?.get("message")?.let { (it as? JsonPrimitive)?.content }
                        ?: "turn: $status"
                    _events.tryEmit(CodexEvent.TurnFailed(threadId, turnId, message, status == "interrupted"))
                } else {
                    _events.tryEmit(CodexEvent.TurnCompleted(threadId, turnId, status))
                }
            }
            CodexMethods.ERROR -> {
                val message = ((params["error"] as? JsonObject)?.get("message") as? JsonPrimitive)?.content
                    ?: (params["message"] as? JsonPrimitive)?.content ?: "error"
                val turnId = (params["turnId"] as? JsonPrimitive)?.content.orEmpty()
                if ((params["willRetry"] as? JsonPrimitive)?.content == "false" && threadId.isNotBlank() && turnId.isNotBlank()) {
                    _events.tryEmit(CodexEvent.TurnFailed(threadId, turnId, message))
                } else {
                    _events.tryEmit(CodexEvent.Notice(message))
                }
            }
            CodexMethods.WARNING, CodexMethods.CONFIG_WARNING -> {
                val message = (params["message"] as? JsonPrimitive)?.content
                    ?: (params["summary"] as? JsonPrimitive)?.content
                    ?: method
                _events.tryEmit(CodexEvent.Notice(message))
            }
            CodexMethods.ACCOUNT_LOGIN_COMPLETED -> {
                val loginId = (params["loginId"] as? JsonPrimitive)?.content
                val success = (params["success"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
                val error = (params["error"] as? JsonPrimitive)?.content
                _events.tryEmit(CodexEvent.LoginCompleted(loginId, success, error))
            }
            CodexMethods.ACCOUNT_UPDATED -> {
                val account = params["account"] as? JsonObject
                _events.tryEmit(CodexEvent.AccountUpdated(account))
            }
            else -> FileLogger.d(TAG, "← 通知 $method")
        }
    }

    private fun drainStderr(p: Process) {
        val reader = p.errorStream.bufferedReader()
        runCatching {
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isNotBlank()) FileLogger.i(TAG, "stderr: $line")
            }
        }
    }

    private fun logExitCode(p: Process) {
        val exited = runCatching { p.waitFor(EXIT_WAIT_MS, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        val code = if (exited) runCatching { p.exitValue() }.getOrNull() else null
        if (code != null) FileLogger.i(TAG, "进程已退出 exitCode=$code")
    }

    private fun failAllPending(reason: String) {
        pending.keys.toList().forEach { id ->
            pending.remove(id)?.completeExceptionally(CodexException(message = reason))
        }
        serverRequests.keys.toList().forEach { id ->
            serverRequests.remove(id)?.completeExceptionally(CodexException(message = reason))
        }
    }
}
