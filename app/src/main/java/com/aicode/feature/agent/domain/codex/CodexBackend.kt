package com.aicode.feature.agent.domain.codex

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.container.ContainerProfile
import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class McpToolOutput(val response: JsonObject, val display: String, val failed: Boolean)

internal object CodexMcpBridge {
    private val name = Regex("[A-Za-z0-9_.-]{1,128}")

    fun validNames(server: String, environmentId: String?, tool: String) =
        name.matches(server) && name.matches(tool) &&
            (environmentId == null || (environmentId.isNotBlank() && environmentId.length <= 128 && environmentId.none { it.isISOControl() }))

    fun accepts(
        target: CodexBackend.CompactTarget, current: CodexBackend.CompactTarget?,
        owner: String?, thread: String?, turnId: String?, activeTurnId: String?, ownsTurn: Boolean
    ) = target == current && target.matches(owner, thread) &&
        (turnId == null || (turnId.isNotBlank() && turnId == activeTurnId && ownsTurn))

    fun failure() = response("MCP 工具调用失败", true)

    private fun response(message: String, failed: Boolean): McpToolOutput {
        return McpToolOutput(CodexBrowserTool.result(!failed, message), message, failed)
    }

    fun output(result: JsonObject): McpToolOutput {
        val content = result["content"]
        val structured = result["structuredContent"]
        if (content != null && content != JsonNull && content !is JsonArray) return failure()
        if (structured != null && structured != JsonNull && structured !is JsonObject) return failure()
        if (content !is JsonArray && structured !is JsonObject) return failure()
        if (content is JsonArray && content.take(32).any { it !is JsonObject || (it["type"] as? JsonPrimitive)?.isString != true }) return failure()
        val flag = result["isError"]
        if (flag != null && flag != JsonNull && flag != JsonPrimitive(true) && flag != JsonPrimitive(false)) return failure()
        val display = mcpDisplay(buildJsonObject {
            put("type", "mcpToolCall")
            put("result", result)
        })
        val failed = display.failed || listOf(result["errors"], (structured as? JsonObject)?.get("errors")).any {
            it != null && it != JsonNull && (it !is JsonArray || it.isNotEmpty())
        }
        val text = display.text.ifBlank { if (failed) "MCP 工具调用失败" else "MCP 工具调用完成" }
        val safeText = if (text.contains("binary", ignoreCase = true) || text.contains('\u0000')) "[已隐藏]" else text
        return response(safeText, failed)
    }
}

internal const val CODEX_THREAD_LIMIT = "features.multi_agent_v2.max_concurrent_threads_per_session"

internal fun nativeSubagentConfigArgs(maxSubagents: Int): List<String> {
    val totalThreads = maxSubagents.coerceAtLeast(1) + 1
    return listOf(
        "-c", "agents.enabled=true",
        "-c", "features.multi_agent_v2.enabled=true",
        "-c", "features.multi_agent_v2.disable_native_tools=false",
        "-c", "$CODEX_THREAD_LIMIT=$totalThreads"
    )
}

internal fun codexRuntimeArgs(
    compactPercent: Int?, goalTokens: Int?, customProvider: String?, retries: Int?
): List<String> = buildList {
    if (compactPercent != null) {
        add("-c")
        add("model_post_turn_compact_threshold_percent=$compactPercent")
    }
    if (goalTokens != null) {
        add("-c")
        add("goals.max_goal_token_budget=$goalTokens")
    }
    if (customProvider != null && retries != null) {
        val prefix = "model_providers.$customProvider"
        add("-c")
        add("$prefix.request_max_retries=$retries")
        add("-c")
        add("$prefix.stream_max_retries=$retries")
    }
}

internal class CodexCursors {
    private val seen = mutableSetOf<String>()
    var next: String? = null
        private set

    fun advance(cursor: String?): Boolean {
        next = cursor?.takeIf { it.isNotBlank() }
        if (next == null) return true
        if (seen.size < 999 && seen.add(requireNotNull(cursor))) return true
        next = null
        return false
    }
}

/**
 * Codex 后端：把 `codex app-server` 作为 AiCodeX 的一个 Agent 引擎。
 *
 * 对外只暴露三件事：
 * - [detect]：容器里有没有装 codex、版本是多少；
 * - [open]：为一个会话打开 [CodexSession]（同一会话且配置一致时复用）；
 * - [close]：结束会话并释放子进程。
 */
class CodexBackend(
    private val engine: LinuxContainerEngine,
    private val runtimeProfile: ContainerProfile? = null,
    private val providerStore: CodexProviderStore? = null,
    private val threadDirectory: File? = null
) {

    private companion object {
        const val TAG = "CodexBackend"
        const val ROOT_MARKER = "root-enabled"
        const val TEAM_THREAD_READ = "thread/read"
        val threadScope = Regex("[0-9a-f]{64}(?::(?:$ROOT_MARKER:)?[0-9a-f]{64})?")
    }

    /** 检测结果。 */
    data class Detection(
        val installed: Boolean,
        val version: String? = null,
        val error: String? = null
    )

    private val _detection = MutableStateFlow<Detection?>(null)
    val detection: StateFlow<Detection?> = _detection.asStateFlow()

    private val clientMutex = Mutex()
    private var client: CodexAppServerClient? = null
    private var session: CodexSession? = null
    private data class ChatRun(val session: CodexSession, val client: CodexAppServerClient, val team: Boolean)
    // 从 open 返回到 turn/start 之间也必须保留客户端，此时还没有 turnId。
    private val chatRuns = ConcurrentHashMap<String, ChatRun>()
    private data class SessionConfig(
        val project: String?, val cwd: String?, val model: String?, val effort: String?,
        val approval: String, val autoReview: Boolean, val sandbox: String, val revision: String?, val sessionId: String?, val team: Boolean,
        val pluginTools: List<JsonObject>, val providerOverride: Pair<Boolean, String?>,
        val instructions: String?, val rootEnabled: Boolean, val runtimeArgs: List<String>
    )

    data class CompactTarget(val sessionId: String, val threadId: String) {
        fun matches(owner: String?, thread: String?): Boolean =
            sessionId.isNotBlank() && threadId.isNotBlank() && sessionId == owner && threadId == thread
    }

    enum class CompactResult { Submitted, Rejected, Failed }

    private val _compactTarget = MutableStateFlow<CompactTarget?>(null)
    val compactTarget = _compactTarget.asStateFlow()

    private var sessionConfig: SessionConfig? = null
    private var clientRevision: String? = null

    /** 在容器里探测 codex 是否可用。 */
    suspend fun detect(projectPath: String? = null): Detection = probe(projectPath, force = false)

    private suspend fun probe(projectPath: String?, force: Boolean): Detection {
        val result = runCatching {
            val profile = engine.selectedProfile()
            val program = engine.prepareCodex(profile, force)
            check(engine.selectedProfile() == profile) { "Container profile changed" }
            engine.runCommandSyncWithExit(
                command = "'$program' --version",
                projectPath = projectPath,
                timeoutMs = 30_000L
            )
        }.getOrElse { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            val d = Detection(installed = false, error = e.message)
            _detection.value = d
            return d
        }
        val out = result.output.trim()
        val version = out.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("codex-cli ") }
        val d = if (result.exitCode != 0 || version == null) {
            Detection(false, error = out.takeLast(500).ifBlank { "Codex version check failed" })
        } else {
            Detection(installed = true, version = version)
        }
        _detection.value = d
        FileLogger.i(TAG, "codex 检测: installed=${d.installed} version=${d.version} error=${d.error}")
        return d
    }

    /** 打开（或复用）一个 Codex 会话。projectPath 变化时重建子进程。 */
    suspend fun open(
        projectPath: String?,
        cwd: String? = projectPath,
        model: String? = null,
        effort: String? = null,
        approvalPolicy: String = "on-request",
        autoReview: Boolean = false,
        sandboxMode: String = "workspace-write",
        sessionId: String? = null,
        team: Boolean = false,
        pluginTools: List<JsonObject> = emptyList(),
        providerOverride: Pair<Boolean, String?> = false to null,
        baseInstructions: String? = null,
        historyFallback: String? = null,
        rootEnabled: Boolean = false,
        subagentMaxRunning: Int? = null,
        compactPercent: Int? = null,
        goalTokens: Int? = null,
        networkRetries: Int? = null
    ): CodexSession {
        return clientMutex.withLock {
            val profile = runtimeProfile ?: engine.selectedProfile()
            val selection = if (providerOverride.first) providerOverride else false to null
            require(selection.second == null || providerStore != null) { "供应商不存在" }
            val launch = providerStore?.launchConfig(selection, model, _detection.value?.version)
            val args = if (selection.first && launch == null) {
                listOf("-c", "model_provider=\"openai\"")
            } else launch?.args.orEmpty()
            val modelId = model?.takeIf { it.isNotBlank() } ?: launch?.model
            val options = launch?.profiles?.get(modelId.orEmpty()).cliEfforts()
            val cliEffort = effort?.takeIf { it.isNotEmpty() && it in options }
            val deepSeek = modelId?.contains("deepseek", ignoreCase = true) == true
            val nativeSubagentArgs = if (subagentMaxRunning != null) {
                nativeSubagentConfigArgs(subagentMaxRunning)
            } else emptyList()
            val customProvider = launch?.args?.single { it.startsWith("model_provider=") }
                ?.substringAfter('=')?.removeSurrounding("\"")
            val runtimeArgs = nativeSubagentArgs + codexRuntimeArgs(compactPercent, goalTokens, customProvider, networkRetries)
            val config = SessionConfig(projectPath, cwd, modelId, cliEffort,
                approvalPolicy, autoReview, sandboxMode, launch?.revision, sessionId, team, pluginTools.toList(), selection,
                baseInstructions, rootEnabled, runtimeArgs)
            val configuredArgs = args + runtimeArgs
            val owner = sessionId?.takeIf { it.isNotBlank() }
            val provider = customProvider ?: "openai"
            val toolScope = config.pluginTools.map { it.toString() }.sorted().joinToString("\u0000")
            val environment = arrayOf(owner, profile.id, projectPath, cwd, provider, launch?.revision)
            val saved = owner?.let { readThread(it) }
            fun binding(connection: CodexAppServerClient) = threadBinding(environment, saved, modelId, toolScope,
                if (!deepSeek) "" else if (connection.dynamicTools.mcpLoaded) connection.dynamicTools.mcpFingerprint() else null,
                historyFallback, rootEnabled)
            session?.let { existing ->
                val currentClient = client
                if (sessionConfig == config && currentClient?.runningIn(profile) == true) {
                    if (deepSeek && !currentClient.dynamicTools.mcpLoaded) currentClient.loadMcpDynamicTools()
                    if (owner == null || binding(currentClient).resumeId == existing.threadId) {
                        if (owner != null) chatRuns[owner] = ChatRun(existing, currentClient, team)
                        return@withLock existing
                    }
                }
            }
            check(owner == null || !chatRuns.containsKey(owner))
            detachCurrent()
            var createdClient: CodexAppServerClient? = null
            var createdSession: CodexSession? = null
            var lastFailure: Throwable? = null
            for (attempt in 0..1) {
                val created = CodexAppServerClient(
                    engine = engine,
                    projectPath = projectPath,
                    programArgs = configuredArgs + listOf("app-server", "--listen", "stdio://"),
                    extraEnv = launch?.env.orEmpty(),
                    runtimeProfile = profile,
                    pluginTools = config.pluginTools,
                    rootEnabled = config.rootEnabled
                )
                var initialized = false
                try {
                    created.initialize()
                    initialized = true
                    if (deepSeek) created.loadMcpDynamicTools()
                    val plan = binding(created)
                    val candidate = CodexSession(created, cwd = cwd, model = config.model, baseInstructions = baseInstructions,
                        effort = config.effort, approvalPolicy = approvalPolicy, autoReview = config.autoReview, sandboxMode = sandboxMode,
                        resumeId = plan.resumeId, expectedProvider = provider, historyFallback = plan.history,
                        imageInput = launch?.profiles?.get(modelId.orEmpty())?.imageInput, team = team)
                    val id = candidate.start()
                    val scope = if (saved == null && deepSeek) binding(created).scope else plan.scope
                    if (owner != null && saved != (scope to id)) saveThread(owner, scope, id)
                    createdClient = created
                    createdSession = candidate
                    break
                } catch (e: Throwable) {
                    val retryable = !initialized && e is CodexException && e.rpcCode == null && created.disconnected.isCompleted
                    created.close()
                    if (e is CancellationException || !retryable) throw e
                    lastFailure = e
                    FileLogger.w(TAG, "Codex 执行环境启动第 ${attempt + 1} 次失败${if (attempt == 0) "，正在自动重试" else ""}", e)
                    if (attempt == 0) delay(200L)
                }
            }
            val created = createdClient ?: throw requireNotNull(lastFailure)
            val s = requireNotNull(createdSession)
            client = created
            session = s
            sessionConfig = config
            val threadId = s.threadId
            if (!sessionId.isNullOrBlank() && !threadId.isNullOrBlank()) {
                _compactTarget.value = CompactTarget(sessionId, threadId)
            }
            clientRevision = launch?.revision
            if (owner != null) chatRuns[owner] = ChatRun(s, created, team)
            s
        }
    }

    internal suspend fun releaseRun(owner: String, finished: CodexSession) = clientMutex.withLock {
        val run = chatRuns[owner] ?: return@withLock
        if (run.session !== finished) return@withLock
        chatRuns.remove(owner)
        if (finished !== session) run.client.close()
    }

    private val memoryThreads = mutableMapOf<String, Pair<String, String>>()

    private fun fingerprint(vararg fields: String?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (field in fields) {
            digest.update("${field?.length ?: -1}:".toByteArray())
            if (field != null) digest.update(field.toByteArray())
        }
        return java.math.BigInteger(1, digest.digest()).toString(16).padStart(64, '0')
    }

    internal data class ThreadBinding(val scope: String, val resumeId: String?, val history: String?)

    internal fun threadBinding(
        environment: Array<out String?>, saved: Pair<String, String>?, model: String?, tools: String,
        mcp: String?, history: String?, rootEnabled: Boolean = false
    ): ThreadBinding {
        val base = fingerprint(*environment)
        val previous = saved?.first
        val rootScope = "$base:$ROOT_MARKER:"
        // 六字段记录也用于手工恢复和分叉，不能用当前工具清单推断原 rollout 的工具。
        if (saved != null && previous == base && !rootEnabled) return ThreadBinding(base, saved.second, null)
        if (mcp == null && saved != null) {
            val savedRootEnabled = saved.first.startsWith(rootScope)
            if (rootEnabled == savedRootEnabled && saved.first.startsWith("$base:")) {
                return ThreadBinding(saved.first, saved.second, null)
            }
            error("MCP 工具清单暂不可用，请重试，原线程绑定已保留")
        }
        val toolVersion = if (environment.getOrNull(2).isNullOrBlank()) "dynamic-tools-v5" else "dynamic-tools-v6"
        val toolFingerprint = if (rootEnabled) {
            fingerprint(tools, mcp.orEmpty(), toolVersion, "android-root-v1")
        } else {
            fingerprint(tools, mcp.orEmpty(), toolVersion)
        }
        val scope = if (rootEnabled) "$rootScope$toolFingerprint" else "$base:$toolFingerprint"
        if (saved != null && previous == base && rootEnabled) {
            return ThreadBinding(scope, null, history?.takeIf { it.isNotBlank() })
        }
        if (saved != null && previous.orEmpty().startsWith("$base:") &&
            rootEnabled != previous.orEmpty().startsWith(rootScope)
        ) {
            return ThreadBinding(scope, null, history?.takeIf { it.isNotBlank() })
        }
        if (saved == null) return ThreadBinding(scope, null, null)
        val fallback = history?.takeIf { it.isNotBlank() }
        if (previous == scope) return ThreadBinding(scope, saved.second, fallback)
        if (saved.first.startsWith("$base:")) {
            // CLI 0.179 仅在 thread/start 接受动态工具。
            return if (fallback != null) ThreadBinding(scope, null, fallback)
            else ThreadBinding(saved.first, saved.second, null)
        }
        val efforts = listOf(null, "none", "minimal", "low", "medium", "high", "xhigh", "max")
        val compatible = efforts.any { effort ->
            previous == fingerprint(*environment, model, effort, tools, "dynamic-tools-v3") ||
                previous == fingerprint(*environment, model, effort, tools, mcp, "dynamic-tools-v4")
        }
        check(compatible) { "无法确认 Codex 线程的项目、容器、供应商或旧版工具配置一致，请恢复原配置或新建会话" }
        return ThreadBinding(scope, saved.second, fallback)
    }

    private suspend fun readThread(owner: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        val entry = if (threadDirectory == null) memoryThreads[owner] else {
            val file = File(threadDirectory, fingerprint(owner))
            if (Files.notExists(file.toPath())) return@withContext null
            val lines = file.readLines()
            check(lines.size == 2 && lines[1].isNotBlank() && lines[1].none(Char::isWhitespace) &&
                threadScope.matches(lines[0])) { "Codex 会话记录损坏" }
            lines[0] to lines[1]
        } ?: return@withContext null
        entry
    }

    private suspend fun saveThread(owner: String, scope: String, id: String) = withContext(Dispatchers.IO) {
        val dir = threadDirectory
        if (dir == null) {
            memoryThreads[owner] = scope to id
        } else {
            check(dir.mkdirs() || dir.isDirectory) { "无法创建 Codex 会话目录" }
            val temp = File.createTempFile("thread", null, dir)
            try {
                temp.outputStream().use { it.write("$scope\n$id".toByteArray()); it.fd.sync() }
                Files.move(temp.toPath(), File(dir, fingerprint(owner)).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }
        Unit
    }

    suspend fun forgetSession(sessionId: String) = clientMutex.withLock {
        val run = chatRuns.remove(sessionId)
        if (sessionConfig?.sessionId == sessionId) detachCurrent() else run?.client?.close()
        memoryThreads.remove(sessionId)
        if (threadDirectory != null) withContext(Dispatchers.IO) {
            Files.deleteIfExists(File(threadDirectory, fingerprint(sessionId)).toPath())
        }
        Unit
    }

    /** 当前 app-server 的事件流（含登录完成等账号事件）。 */
    fun events(): Flow<CodexEvent> = client?.events ?: emptyFlow()

    /** 确保 app-server 客户端已创建并启动（账号设置页等不依赖会话的场景）。 */
    suspend fun ensureClient(projectPath: String? = null): Boolean = clientMutex.withLock {
        val profile = runtimeProfile ?: engine.selectedProfile()
        val launch = try {
            providerStore?.launchConfig(codexVersion = _detection.value?.version)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withLock false
        }
        if (sessionConfig?.providerOverride?.first != true && clientRevision == launch?.revision &&
            client?.runningIn(profile) == true
        ) return@withLock true
        if (session != null && client?.runningIn(profile) == true) return@withLock true
        detachCurrent()
        val c = CodexAppServerClient(
            engine = engine,
            projectPath = projectPath,
            programArgs = (launch?.args.orEmpty()) + listOf("app-server", "--listen", "stdio://"),
            extraEnv = launch?.env.orEmpty(),
            runtimeProfile = profile
        )
        try {
            c.initialize()
            client = c
            clientRevision = launch?.revision
            true
        } catch (e: Exception) {
            c.close()
            if (e is kotlinx.coroutines.CancellationException) throw e
            false
        }
    }

    suspend fun install(projectPath: String? = null): Detection = probe(projectPath, force = true)

    /** 读取当前登录账号（account/read）。 */
    suspend fun accountRead(refreshToken: Boolean = false): JsonObject? {
        val c = client ?: return null
        return runCatching {
            c.request(CodexMethods.ACCOUNT_READ, buildJsonObject { put("refreshToken", refreshToken) })
        }.getOrNull()
    }

    /** 开始登录（account/login/start）。type: chatgptDeviceCode / chatgpt / apiKey。 */
    suspend fun loginStart(type: String = "chatgptDeviceCode", apiKey: String? = null): JsonObject? {
        val c = client ?: return null
        return runCatching {
            c.request(
                CodexMethods.ACCOUNT_LOGIN_START,
                buildJsonObject {
                    put("type", type)
                    apiKey?.let { put("apiKey", it) }
                }
            )
        }.getOrNull()
    }

    /** 取消登录（account/login/cancel）。 */
    suspend fun loginCancel(loginId: String): Boolean {
        val c = client ?: return false
        return runCatching {
            c.request(CodexMethods.ACCOUNT_LOGIN_CANCEL, buildJsonObject { put("loginId", loginId) })
            true
        }.getOrDefault(false)
    }

    /** 退出登录（account/logout）。 */
    suspend fun logout(): Boolean {
        val c = client ?: return false
        return runCatching {
            c.request(CodexMethods.ACCOUNT_LOGOUT, buildJsonObject {})
            true
        }.getOrDefault(false)
    }

    /** 读取账号额度（account/rateLimits/read）。 */
    suspend fun rateLimits(): JsonObject? {
        val c = client ?: return null
        return runCatching {
            c.request(CodexMethods.ACCOUNT_RATE_LIMITS, buildJsonObject {})
        }.getOrNull()
    }

    internal suspend fun extensionRequest(method: String, params: JsonObject? = null): JsonObject {
        if (client == null) check(ensureClient())
        return checkNotNull(client).request(method, params, closeOnFailure = false)
    }

    /** 一个可选的 Codex 模型。 */
    data class CodexModel(
        val id: String,
        val displayName: String,
        val efforts: List<String> = emptyList(),
        val defaultEffort: String? = null,
        val imageInput: Boolean? = null
    )

    internal suspend fun supportsImageInput(owner: String, target: CodexSession): Boolean? {
        target.imageInput?.let { return it }
        val id = target.resolvedModel ?: return null
        val connection = chatRuns[owner]?.takeIf { it.session === target }?.client ?: return null
        return try {
            kotlinx.coroutines.withTimeoutOrNull(4000L) {
                collectModels { connection.request(CodexMethods.MODEL_LIST, it, closeOnFailure = false) }
                    .firstOrNull { it.id == id }?.imageInput
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** 拉取 Codex 可用模型列表（model/list）。 */
    suspend fun listModels(): List<CodexModel> {
        if (client == null) check(ensureClient()) { "Codex app-server" }
        val c = checkNotNull(client)
        return collectModels { params -> c.request(CodexMethods.MODEL_LIST, params) }
    }

    internal suspend fun collectModels(request: suspend (JsonObject) -> JsonObject): List<CodexModel> {
        val models = linkedMapOf<String, CodexModel>()
        val pages = CodexCursors()
        do {
            val page = request(pageParams(pages.next, 50))
            for (model in parseModels(page["data"] as JsonArray)) models.putIfAbsent(model.id, model)
            check(pages.advance(page.nextCursor())) { "model/list: repeated cursor or page limit" }
        } while (pages.next != null)
        return models.values.toList()
    }

    private fun parseModels(data: JsonArray): List<CodexModel> {
        return data.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.text("id") ?: return@mapNotNull null
            val name = obj.text("displayName") ?: id
            val efforts = (obj["supportedReasoningEfforts"] as? JsonArray)?.mapNotNull { e ->
                (e as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
                    ?: (e as? JsonObject)?.text("reasoningEffort")
            } ?: emptyList()
            CodexModel(
                id = id,
                displayName = name,
                efforts = efforts,
                defaultEffort = obj.text("defaultReasoningEffort"),
                imageInput = (obj["inputModalities"] as? JsonArray)?.mapNotNull { mode ->
                    (mode as? JsonPrimitive)?.takeIf { it.isString }?.content
                }?.takeIf { it.isNotEmpty() }?.contains("image")
            )
        }
    }

    /** 一个 Codex 线程摘要。 */
    data class CodexThread(val id: String, val title: String = "", val updatedAt: Long = 0)

    data class ThreadPage(val threads: List<CodexThread>, val nextCursor: String?)
    data class ThreadOwner(val id: String, val project: String, val provider: Pair<Boolean, String?>)

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)
        ?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun JsonObject.nextCursor(): String? {
        val value = get("nextCursor") ?: return null
        if (value == JsonNull) return null
        require(value is JsonPrimitive && value.isString)
        return value.content.takeIf { it.isNotBlank() }
    }

    private fun pageParams(cursor: String?, limit: Int) = buildJsonObject {
        put("limit", limit)
        cursor?.let { put("cursor", it) }
    }

    internal fun threadPage(result: JsonObject): ThreadPage {
        val threads = (result["data"] as JsonArray).map { element ->
            val obj = element as JsonObject
            CodexThread(
                id = requireNotNull(obj.text("id")),
                title = obj.text("name") ?: obj.text("title") ?: obj.text("preview").orEmpty(),
                updatedAt = (obj["updatedAt"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
            )
        }
        return ThreadPage(threads.distinctBy { it.id }, result.nextCursor())
    }

    // 设置页的查询不能替换正在处理聊天事件的客户端。
    private suspend fun threadRequest(
        owner: ThreadOwner?, method: String, params: JsonObject
    ): Pair<JsonObject, String> {
        val profile = runtimeProfile ?: engine.selectedProfile()
        val selection = owner?.provider?.takeIf { it.first } ?: (false to null)
        require(selection.second == null || providerStore != null) { "供应商不存在" }
        val launch = providerStore?.launchConfig(selection, codexVersion = _detection.value?.version)
        val args = launch?.args ?: if (selection.first) listOf("-c", "model_provider=\"openai\"") else emptyList()
        val provider = launch?.args?.single { it.startsWith("model_provider=") }
            ?.substringAfter('=')?.removeSurrounding("\"") ?: "openai"
        val c = CodexAppServerClient(engine, owner?.project,
            args + listOf("app-server", "--listen", "stdio://"), launch?.env.orEmpty(), profile)
        try {
            c.initialize()
            val result = c.request(method, params)
            if (method == CodexMethods.THREAD_RESUME || method == CodexMethods.THREAD_FORK) {
                check(result.text("modelProvider") == provider &&
                    (result["thread"] as? JsonObject)?.text("modelProvider") == provider)
            }
            return result to fingerprint(owner?.id, profile.id, owner?.project, "/root/workspace", provider, launch?.revision)
        } finally {
            c.close()
        }
    }

    suspend fun listThreadsPage(cursor: String? = null, limit: Int = 50, archived: Boolean = false): ThreadPage {
        val params = buildJsonObject {
            pageParams(cursor, limit).forEach { (key, value) -> put(key, value) }
            put("archived", archived)
        }
        val result = threadRequest(null, CodexMethods.THREAD_LIST, params).first
        return threadPage(result)
    }

    internal fun bindingId(result: JsonObject, source: String, fork: Boolean): String {
        val id = requireNotNull((result["thread"] as? JsonObject)?.text("id"))
        require((id != source) == fork && '\n' !in id && '\r' !in id)
        return id
    }

    suspend fun bindThread(owner: ThreadOwner, source: String, fork: Boolean, selected: suspend () -> Boolean): String {
        require(owner.id.isNotBlank() && owner.project.isNotBlank() && source.isNotBlank())
        check(selected())
        val method = if (fork) CodexMethods.THREAD_FORK else CodexMethods.THREAD_RESUME
        val (result, scope) = threadRequest(owner, method, buildJsonObject {
            put("threadId", source)
            put("cwd", "/root/workspace")
        })
        val id = bindingId(result, source, fork)
        return clientMutex.withLock {
            check(selected())
            saveThread(owner.id, scope, id)
            if (sessionConfig?.sessionId == owner.id) detachCurrent()
            id
        }
    }

    /** 压缩当前线程上下文（thread/compact/start）。 */
    suspend fun compact(target: CompactTarget, stillSelected: () -> Boolean): CompactResult = clientMutex.withLock {
        val c = client ?: return@withLock CompactResult.Rejected
        if (!target.matches(sessionConfig?.sessionId, session?.threadId) ||
            target != _compactTarget.value || !stillSelected()
        ) return@withLock CompactResult.Rejected
        try {
            c.request(CodexMethods.THREAD_COMPACT, buildJsonObject { put("threadId", target.threadId) })
            CompactResult.Submitted
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            CompactResult.Failed
        }
    }

    /** 对当前线程发起代码审查（review/start）。target：uncommittedChanges / baseBranch / commit / custom。 */
    suspend fun review(target: String = "uncommittedChanges", branch: String? = null, sha: String? = null): Boolean {
        val c = client ?: return false
        val tid = session?.threadId ?: return false
        return runCatching {
            c.request(
                CodexMethods.REVIEW_START,
                buildJsonObject {
                    put("threadId", tid)
                    put("delivery", "inline")
                    put(
                        "target",
                        buildJsonObject {
                            put("type", target)
                            branch?.let { put("branch", it) }
                            sha?.let { put("sha", it) }
                        }
                    )
                }
            )
            true
        }.getOrDefault(false)
    }

    suspend fun archiveThread(threadId: String): Boolean = changeThread(CodexMethods.THREAD_ARCHIVE, threadId)

    suspend fun deleteThread(threadId: String): Boolean = changeThread(CodexMethods.THREAD_DELETE, threadId)

    private suspend fun changeThread(method: String, id: String): Boolean {
        threadRequest(null, method, buildJsonObject { put("threadId", id) })
        return true
    }

    suspend fun unarchiveThread(threadId: String): Boolean = changeThread("thread/unarchive", threadId)

    suspend fun renameThread(threadId: String, name: String): Boolean {
        require(name.isNotBlank())
        threadRequest(null, "thread/name/set", buildJsonObject {
            put("threadId", threadId)
            put("name", name.trim())
        })
        return true
    }

    /** 回退线程历史到 beforeTurnId 之前（thread/revert）。 */
    suspend fun revert(beforeTurnId: String): Boolean {
        val c = client ?: return false
        val tid = session?.threadId ?: return false
        return runCatching {
            c.request(
                "thread/revert",
                buildJsonObject {
                    put("threadId", tid)
                    put("beforeTurnId", beforeTurnId)
                }
            )
            true
        }.getOrDefault(false)
    }

    /** 线程 shell 命令（thread/shellCommand，在沙箱外以完整权限运行）。 */
    suspend fun shellCommand(command: String, timeoutMs: Long = 30_000L): Boolean {
        val c = client ?: return false
        val tid = session?.threadId ?: return false
        return runCatching {
            c.request(
                CodexMethods.THREAD_SHELL_COMMAND,
                buildJsonObject {
                    put("threadId", tid)
                    put("command", command)
                    put("timeoutMs", timeoutMs)
                }
            )
            true
        }.getOrDefault(false)
    }

    /** 读取账号信息（account/read）。 */
    suspend fun account(): JsonObject? {
        val c = client ?: return null
        return runCatching { c.request("account/read", buildJsonObject {}) }.getOrNull()
    }

    /** 读取配置（config/read）。 */
    suspend fun configRead(): JsonObject? {
        val c = client ?: return null
        return runCatching { c.request("config/read", buildJsonObject {}) }.getOrNull()
    }

    /** 写单个配置项（config/value/write）。 */
    suspend fun configWrite(key: String, value: String): Boolean {
        val c = client ?: return false
        return runCatching {
            c.request(
                "config/value/write",
                buildJsonObject {
                    put("keyPath", key)
                    put("value", value)
                }
            )
            true
        }.getOrDefault(false)
    }

    /** MCP server 状态（mcpServerStatus/list）。 */
    suspend fun mcpStatus(): JsonObject? {
        val c = client ?: return null
        return runCatching { c.request("mcpServerStatus/list", buildJsonObject {}) }.getOrNull()
    }

    internal suspend fun callMcpTool(
        target: CompactTarget, callerThreadId: String, server: String, environmentId: String?, tool: String,
        arguments: JsonObject, turnId: String?
    ): McpToolOutput {
        val run = chatRuns[target.sessionId] ?: return CodexMcpBridge.failure()
        val c = run.client
        val s = run.session
        fun current() = chatRuns[target.sessionId] === run && s.threadId == target.threadId &&
            s.isRelatedThread(callerThreadId) && (turnId == null || s.ownsTurn(callerThreadId, turnId))
        if (!CodexMcpBridge.validNames(server, environmentId, tool) || !current()) {
            return CodexMcpBridge.failure()
        }
        return try {
            val result = c.request(CodexMethods.MCP_TOOL_CALL, buildJsonObject {
                put("threadId", callerThreadId)
                put("server", server)
                environmentId?.let { put("environmentId", it) }
                put("tool", tool)
                put("arguments", arguments)
            }, closeOnFailure = false)
            if (current()) CodexMcpBridge.output(result) else CodexMcpBridge.failure()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            CodexMcpBridge.failure()
        }
    }

    internal fun ownsThread(target: CompactTarget, threadId: String): Boolean {
        val current = session ?: return false
        return target == compactTarget.value && current.threadId == target.threadId && current.isRelatedThread(threadId)
    }

    /** 后台终端列表（thread/backgroundTerminals/list）。 */
    suspend fun backgroundTerminals(target: CompactTarget, threadId: String = target.threadId): JsonObject? {
        val c = client ?: return null
        val s = session ?: return null
        if (target != compactTarget.value || s.threadId != target.threadId || !s.isRelatedThread(threadId)) return null
        return runCatching {
            val rows = mutableListOf<kotlinx.serialization.json.JsonElement>()
            val seen = mutableSetOf<String>()
            var cursor: String? = null
            do {
                if (compactTarget.value != target || client !== c || !s.isRelatedThread(threadId)) return null
                val page = c.request("thread/backgroundTerminals/list", buildJsonObject {
                    put("threadId", threadId)
                    cursor?.let { put("cursor", it) }
                })
                rows.addAll(page["data"] as? JsonArray ?: return null)
                val next = (page["nextCursor"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                cursor = next?.takeIf { it.isNotBlank() }
                if (cursor != null && !seen.add(cursor)) return null
            } while (cursor != null)
            buildJsonObject { put("data", JsonArray(rows)); put("nextCursor", JsonNull) }
        }.getOrNull()
    }

    /** 终止后台终端（thread/backgroundTerminals/terminate）。 */
    suspend fun terminateBackgroundTerminal(
        target: CompactTarget, processId: String, threadId: String = target.threadId
    ): Boolean {
        val c = client ?: return false
        val s = session ?: return false
        if (target != compactTarget.value || s.threadId != target.threadId || !s.isRelatedThread(threadId) || processId.isBlank()) return false
        return runCatching {
            c.request(
                "thread/backgroundTerminals/terminate",
                buildJsonObject {
                    put("threadId", threadId)
                    put("processId", processId)
                }
            )["terminated"] == JsonPrimitive(true)
        }.getOrDefault(false)
    }

    /** 模糊文件搜索（fuzzyFileSearch）。 */
    suspend fun fuzzySearch(query: String): JsonObject? {
        val c = client ?: return null
        return runCatching {
            c.request("fuzzyFileSearch", buildJsonObject { put("query", query) })
        }.getOrNull()
    }

    private suspend fun readTeamThread(sessionId: String, threadId: String): Pair<ChatRun, CodexTeamThread> {
        require(sessionId.isNotBlank() && threadId.isNotBlank())
        val run = checkNotNull(chatRuns[sessionId]?.takeIf { it.team })
        val parentThreadId = checkNotNull(run.session.threadId)
        require(threadId != parentThreadId)
        val parent = run.client.request(
            TEAM_THREAD_READ,
            buildJsonObject {
                put("threadId", parentThreadId)
                put("includeTurns", false)
            },
            closeOnFailure = false
        )
        val parentThread = parent["thread"] as? JsonObject
            ?: throw CodexException(message = "thread/read 未返回主线程")
        check((parentThread["id"] as? JsonPrimitive)?.content == parentThreadId) {
            "Codex 主线程归属不匹配"
        }
        val protocolSessionId = (parentThread["sessionId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() }
            ?: throw CodexException(message = "thread/read 未返回主线程 sessionId")
        val result = run.client.request(
            TEAM_THREAD_READ,
            buildJsonObject {
                put("threadId", threadId)
                put("includeTurns", true)
            },
            closeOnFailure = false
        )
        check(chatRuns[sessionId] === run && run.session.threadId == parentThreadId) {
            "Codex 主会话已变化"
        }
        return run to CodexTeamThread.fromReadResponse(result, protocolSessionId, threadId, parentThreadId)
    }

    internal suspend fun teamThread(sessionId: String, threadId: String): CodexTeamThread =
        readTeamThread(sessionId, threadId).second

    internal suspend fun teamSteer(sessionId: String, threadId: String, turnId: String, text: String) {
        require(turnId.isNotBlank() && text.isNotBlank())
        val (run, thread) = readTeamThread(sessionId, threadId)
        check(thread.status == "active" && thread.acceptsInput && thread.turnId == turnId) {
            "Codex 子线程当前不接受定向消息"
        }
        val result = run.client.request(
            CodexMethods.TURN_STEER,
            buildJsonObject {
                put("threadId", threadId)
                put("expectedTurnId", turnId)
                put("input", kotlinx.serialization.json.buildJsonArray {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    })
                })
            },
            closeOnFailure = false
        )
        check((result["turnId"] as? JsonPrimitive)?.content == turnId) {
            "Codex 子线程回合已变化"
        }
    }

    internal suspend fun teamInterrupt(sessionId: String, threadId: String, turnId: String) {
        require(turnId.isNotBlank())
        val (run, thread) = readTeamThread(sessionId, threadId)
        check(thread.turnId == turnId && thread.status == "active") { "Codex 子线程当前没有指定活动回合" }
        run.client.request(
            CodexMethods.TURN_INTERRUPT,
            buildJsonObject {
                put("threadId", threadId)
                put("turnId", turnId)
            },
            closeOnFailure = false
        )
    }

    /** 中断当前 turn（停止按钮）。 */
    suspend fun interrupt() {
        session?.interrupt()
    }

    /** 往当前 turn 追加输入（运行中插话）。返回是否成功送达。 */
    suspend fun steer(text: String): Boolean {
        val s = session ?: return false
        return runCatching { s.steer(text); true }.getOrDefault(false)
    }

    private fun detachCurrent() {
        val retained = sessionConfig?.sessionId?.let { chatRuns[it] }
        if (retained?.client !== client) client?.close()
        _compactTarget.value = null
        session = null
        sessionConfig = null
        clientRevision = null
        client = null
    }

    fun close() {
        detachCurrent()
        chatRuns.values.forEach { it.client.close() }
        chatRuns.clear()
    }
}
