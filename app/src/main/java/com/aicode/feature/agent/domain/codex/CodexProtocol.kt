package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Codex app-server 协议常量与报文模型。
 *
 * 协议是「JSON-RPC 2.0 去掉 jsonrpc 字段」的 JSONL 变体：每行一个 JSON 对象，
 * 请求带 id + method + params，响应带 id + result/error，通知只有 method + params。
 * 传输默认 stdio（`codex app-server --listen stdio://`）。
 *
 * 参考：https://developers.openai.com/codex/app-server
 */
object CodexMethods {
    const val INITIALIZE = "initialize"
    const val INITIALIZED = "initialized"
    const val THREAD_START = "thread/start"
    const val THREAD_RESUME = "thread/resume"
    const val THREAD_FORK = "thread/fork"
    const val THREAD_LIST = "thread/list"
    const val THREAD_ARCHIVE = "thread/archive"
    const val THREAD_DELETE = "thread/delete"
    const val THREAD_UNSUBSCRIBE = "thread/unsubscribe"
    const val THREAD_COMPACT = "thread/compact/start"
    const val THREAD_SHELL_COMMAND = "thread/shellCommand"
    const val TURN_START = "turn/start"
    const val TURN_STEER = "turn/steer"
    const val TURN_INTERRUPT = "turn/interrupt"
    const val MODEL_LIST = "model/list"
    const val COMMAND_EXEC = "command/exec"
    const val COMMAND_EXEC_WRITE = "command/exec/write"
    const val REVIEW_START = "review/start"
    const val ACCOUNT_READ = "account/read"
    const val ACCOUNT_LOGIN_START = "account/login/start"
    const val ACCOUNT_LOGIN_CANCEL = "account/login/cancel"
    const val ACCOUNT_LOGOUT = "account/logout"
    const val ACCOUNT_RATE_LIMITS = "account/rateLimits/read"

    // 服务端 → 客户端通知
    const val THREAD_STARTED = "thread/started"
    const val THREAD_STATUS_CHANGED = "thread/status/changed"
    const val THREAD_CLOSED = "thread/closed"
    const val TURN_STARTED = "turn/started"
    const val TURN_COMPLETED = "turn/completed"
    const val TOKEN_USAGE_UPDATED = "thread/tokenUsage/updated"
    const val ITEM_STARTED = "item/started"
    const val ITEM_COMPLETED = "item/completed"
    const val ITEM_AGENT_MESSAGE_DELTA = "item/agentMessage/delta"
    const val SUMMARY_DELTA = "item/reasoning/summaryTextDelta"
    const val SUMMARY_PART = "item/reasoning/summaryPartAdded"
    const val ITEM_COMMAND_OUTPUT_DELTA = "item/commandExecution/outputDelta"
    const val ITEM_FILE_CHANGE_DELTA = "item/fileChange/outputDelta"
    const val ERROR = "error"
    const val WARNING = "warning"
    const val CONFIG_WARNING = "configWarning"
    const val ACCOUNT_LOGIN_COMPLETED = "account/login/completed"
    const val ACCOUNT_UPDATED = "account/updated"

    // 服务端 → 客户端请求（需要客户端应答）
    const val TOOL_CALL = "item/tool/call"
    const val MCP_STATUS_LIST = "mcpServerStatus/list"
    const val MCP_TOOL_CALL = "mcpServer/tool/call"
    const val COMMAND_EXEC_APPROVAL = "item/commandExecution/requestApproval"
    const val FILE_CHANGE_APPROVAL = "item/fileChange/requestApproval"
    const val PERMISSIONS_APPROVAL = "item/permissions/requestApproval"
    const val USER_INPUT_REQUEST = "item/tool/requestUserInput"
}

/** 客户端 → 服务端请求（无 jsonrpc 字段）。 */
@Serializable
data class CodexRpcRequest(
    val id: Long,
    val method: String,
    val params: JsonElement? = null
)

/** 客户端 → 服务端通知（无 id）。 */
@Serializable
data class CodexRpcNotification(
    val method: String,
    val params: JsonElement? = null
)

/** 服务端 → 客户端响应。 */
@Serializable
data class CodexRpcResponse(
    val id: Long? = null,
    val result: JsonObject? = null,
    val error: CodexRpcError? = null
)

@Serializable
data class CodexRpcError(
    val code: Int = 0,
    val message: String = "",
    val data: JsonElement? = null
)

/** Codex 协议调用失败。 */
class CodexException(
    val rpcCode: Int? = null,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/** 服务端主动发来的通知（method + params）。 */
data class CodexNotification(
    val method: String,
    val params: JsonObject
)

/** 服务端主动发来的请求（需要客户端回响应）。 */
data class CodexServerRequest(
    val id: JsonElement,
    val method: String,
    val params: JsonObject
)

data class CodexTokenUsage(
    val inputTokens: Long,
    val outputTokens: Long,
    val cachedInputTokens: Long,
    val cacheWriteInputTokens: Long = 0
) {
    operator fun minus(other: CodexTokenUsage) = CodexTokenUsage(
        inputTokens - other.inputTokens, outputTokens - other.outputTokens,
        cachedInputTokens - other.cachedInputTokens, cacheWriteInputTokens - other.cacheWriteInputTokens
    )

    fun valid() = inputTokens >= 0 && outputTokens >= 0 &&
        cachedInputTokens in 0L..inputTokens && cacheWriteInputTokens >= 0
}

internal fun parseTokenUsage(params: JsonObject): CodexEvent.TokenUsageUpdated? {
    fun id(key: String) = (params[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
    val usage = params["tokenUsage"] as? JsonObject ?: return null
    fun breakdown(key: String): CodexTokenUsage? {
        val obj = usage[key] as? JsonObject ?: return null
        fun count(name: String) = (obj[name] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        return CodexTokenUsage(
            count("inputTokens") ?: return null,
            count("outputTokens") ?: return null,
            count("cachedInputTokens") ?: return null,
            if ("cacheWriteInputTokens" in obj) count("cacheWriteInputTokens") ?: return null else 0L
        ).takeIf { it.valid() }
    }
    return CodexEvent.TokenUsageUpdated(
        id("threadId") ?: return null, id("turnId") ?: return null,
        breakdown("total") ?: return null, breakdown("last") ?: return null
    )
}

/** 解析后的 Codex 事件，供 UI / 会话层消费。 */
sealed interface CodexEvent {
    /** 线程已启动。 */
    data class ThreadStarted(val threadId: String, val parentThreadId: String? = null) : CodexEvent

    /** 一轮开始。 */
    data class TurnStarted(val threadId: String, val turnId: String) : CodexEvent

    /** 助手文本增量。 */
    data class AgentMessageDelta(val threadId: String, val itemId: String, val delta: String, val turnId: String? = null) : CodexEvent

    /** 公开摘要；空增量表示新段开始。 */
    data class ReasoningDelta(val threadId: String, val itemId: String, val delta: String, val summaryIndex: Int?, val turnId: String? = null) : CodexEvent

    /** 命令输出增量。 */
    data class CommandOutputDelta(val threadId: String, val itemId: String, val delta: String, val turnId: String? = null) : CodexEvent

    /** 某个 item 开始（commandExecution / fileChange 等）。 */
    data class ItemStarted(val threadId: String, val item: JsonObject, val turnId: String? = null) : CodexEvent

    /** 某个 item 完成（agentMessage / commandExecution / fileChange / reasoning 等）。 */
    data class ItemCompleted(val threadId: String, val item: JsonObject, val turnId: String? = null) : CodexEvent

    /** 一轮完成。 */
    data class TurnCompleted(
        val threadId: String, val turnId: String, val status: String, val turn: JsonObject? = null
    ) : CodexEvent

    data class TokenUsageUpdated(
        val threadId: String, val turnId: String, val total: CodexTokenUsage, val last: CodexTokenUsage
    ) : CodexEvent

    /** 一轮失败。 */
    data class TurnFailed(val threadId: String, val turnId: String, val message: String, val interrupted: Boolean = false) : CodexEvent

    /** 非致命错误 / 警告。 */
    data class Notice(val message: String) : CodexEvent

    data class BrowserCall(val threadId: String, val requestId: String, val arguments: JsonObject, val turnId: String? = null) : CodexEvent
    data class RootCall(val threadId: String, val requestId: String, val command: String, val turnId: String? = null) : CodexEvent
    data class WorkspaceRead(val threadId: String, val requestId: String, val path: String, val turnId: String) : CodexEvent

    data class PluginCall(
        val threadId: String, val requestId: String, val name: String, val arguments: JsonObject, val turnId: String? = null
    ) : CodexEvent

    data class McpCall(
        val threadId: String,
        val turnId: String?,
        val requestId: String,
        val server: String,
        val environmentId: String?,
        val tool: String,
        val arguments: JsonObject
    ) : CodexEvent

    /** 服务端请求审批（命令执行 / 文件修改 / 权限）。 */
    data class ApprovalRequested(val request: CodexServerRequest) : CodexEvent
    data class Progress(val threadId: String, val method: String, val params: JsonObject) : CodexEvent

    /** 登录流程完成（成功或失败）。 */
    data class LoginCompleted(val loginId: String?, val success: Boolean, val error: String?) : CodexEvent

    /** 账号状态变化（登录 / 退出 / 切换）。 */
    data class AccountUpdated(val account: JsonObject?) : CodexEvent
    data class RateLimitsUpdated(val params: JsonObject) : CodexEvent
}
