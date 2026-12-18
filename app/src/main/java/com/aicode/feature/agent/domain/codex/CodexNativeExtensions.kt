package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*

internal enum class ExtensionPage(val label: String, val method: String) {
    Skills("Skills", "skills/list"), Hooks("Hooks", "hooks/list"),
    Plugins("插件", "plugin/list"), Mcp("MCP 状态", "mcpServerStatus/list")
}

internal data class NativeEntry(val name: String, val detail: String, val action: ExtensionAction? = null, val server: NativeMcpServer? = null)
internal data class NativeMcpServer(val environment: String, val auth: String, val tools: List<NativeMcpTool>)
internal data class NativeMcpTool(val name: String, val description: String, val schema: String)
internal data class ExtensionAction(val label: String, val method: String, val params: JsonObject)

private fun JsonObject.value(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.rows(key: String) = getValue(key).jsonArray.map { it.jsonObject }
private fun JsonObject.state() = if (value("enabled") == "true") "已启用" else "已停用"

internal suspend fun CodexBackend.nativeEntries(page: ExtensionPage, refresh: Boolean, thread: String? = null): List<NativeEntry> {
    val result = mutableListOf<NativeEntry>()
    val cursor = CodexCursors()
    do {
        val response = extensionRequest(page.method, buildJsonObject {
            when (page) {
                ExtensionPage.Skills -> put("forceReload", refresh)
                ExtensionPage.Plugins -> put("forceRefetch", refresh)
                ExtensionPage.Mcp -> {
                    cursor.next?.let { put("cursor", it) }
                    thread?.let { put("threadId", it) }
                    put("detail", "full")
                }
                ExtensionPage.Hooks -> Unit
            }
        })
        when (page) {
            ExtensionPage.Mcp -> {
                result += response.rows("data").map { it.serverEntry(thread) }
                check(cursor.advance(response.value("nextCursor")))
            }
            ExtensionPage.Plugins -> {
                for (market in response.rows("marketplaces")) {
                    result += market.rows("plugins").map { it.pluginEntry(market) }
                }
                val errors = response.rows("marketplaceLoadErrors").size
                if (errors > 0) result += NativeEntry("市场加载异常", "$errors 个来源加载失败")
            }
            else -> for (group in response.rows("data")) {
                val errors = group.rows("errors").size
                val warnings = (group["warnings"] as? JsonArray)?.size ?: 0
                if (errors + warnings > 0) result += NativeEntry(group.value("cwd"), "$errors 个错误 · $warnings 个警告")
                if (page == ExtensionPage.Skills) result += group.rows("skills").map { it.skillEntry() }
                else for (hook in group.rows("hooks")) with(hook) {
                    val info = listOf(value("handlerType"), value("matcher"), state(), value("trustStatus"), value("source"))
                    result += NativeEntry(value("eventName"), info.filter { it.isNotBlank() }.joinToString(" · ") + "\n" + value("sourcePath"))
                }
            }
        }
    } while (cursor.next != null)
    return result
}

private fun JsonObject.skillEntry(): NativeEntry {
    val path = value("path")
    val enabled = getValue("enabled").jsonPrimitive.boolean
    val action = if (path.startsWith('/')) ExtensionAction(if (enabled) "停用" else "启用", "skills/config/write", buildJsonObject {
        put("path", path)
        put("enabled", !enabled)
    }) else null
    return NativeEntry(value("name"), "${value("scope")} · ${state()}\n${value("description")}\n$path", action)
}

private fun JsonObject.pluginEntry(market: JsonObject): NativeEntry {
    val name = value("name")
    val id = value("id")
    val path = market.value("path")
    val source = market.value("name")
    val installed = getValue("installed").jsonPrimitive.boolean
    val policy = value("installPolicy")
    val restricted = value("availability") != "AVAILABLE" || value("disabledReason").isNotEmpty()
    val action = when {
        restricted || policy != "AVAILABLE" -> null
        installed && id.isNotBlank() -> ExtensionAction("卸载", "plugin/uninstall", buildJsonObject { put("pluginId", id) })
        !installed && name.isNotBlank() && (path.startsWith('/') || (path.isEmpty() && source.isNotBlank())) ->
            ExtensionAction("安装", "plugin/install", buildJsonObject {
                put("pluginName", name)
                if (path.isEmpty()) put("remoteMarketplaceName", source) else put("marketplacePath", path)
            })
        else -> null
    }
    val status = if (installed) "已安装 · ${state()}" else "未安装"
    val reason = if (restricted) value("disabledReason").ifBlank { value("availability") } else policy
    return NativeEntry(name, "$source · $status" + (if (action == null) " · $reason" else "") + "\n" + path.ifEmpty { id }, action)
}

private fun JsonObject.serverEntry(thread: String?): NativeEntry {
    val name = value("name")
    val env = value("environmentId")
    val auth = value("authStatus")
    val status = value("runtimeStatus").ifEmpty { "未知" }
    val login = name.isNotBlank() && status != "disabled" && (auth == "notLoggedIn" ||
        (auth == "unknown" && status == "authenticationRequired"))
    val action = if (login) ExtensionAction("授权", "mcpServer/oauth/login", buildJsonObject {
        put("name", name)
        if (env.isNotBlank()) put("environmentId", env)
        thread?.let { put("threadId", it) }
    }) else null
    val tools = getValue("tools").jsonObject.values.mapNotNull { element ->
        val tool = element as? JsonObject ?: return@mapNotNull null
        val id = tool.value("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        NativeMcpTool(id, tool.value("description"), tool["inputSchema"].toString())
    }.sortedBy { it.name }
    val available = name.isNotBlank() && !login && status !in listOf("disabled", "authenticationRequired")
    val detail = listOf("$status · $auth · ${tools.size} 个工具", env, value("httpOrigin"),
        if (value("toolsError").isNotEmpty()) "工具发现失败，请刷新重试。" else "")
        .filter { it.isNotBlank() }.joinToString("\n")
    return NativeEntry(name, detail, action, NativeMcpServer(env, auth, if (available) tools else emptyList()))
}

internal suspend fun CodexBackend.testNativeTool(
    thread: String, entry: NativeEntry, tool: NativeMcpTool, arguments: JsonObject
): String {
    val server = requireNotNull(entry.server)
    check(thread.isNotBlank() && thread == compactTarget.value?.threadId && tool in server.tools)
    val result = extensionRequest("mcpServer/tool/call", buildJsonObject {
        put("threadId", thread)
        put("server", entry.name)
        if (server.environment.isNotBlank()) put("environmentId", server.environment)
        put("tool", tool.name)
        put("arguments", arguments)
    })
    val failed = result["isError"]?.jsonPrimitive?.boolean ?: false
    val body = buildString {
        result["structuredContent"]?.let { appendLine(it) }
        for (part in result.getValue("content").jsonArray) {
            if (part is JsonObject && part.value("type") == "text") appendLine(part.value("text"))
            else appendLine(part)
            if (length > 16000) break
        }
    }
    return (if (failed) "工具返回错误" else "调用成功") + "\n" +
        if (body.length > 16000) body.take(16000) + "\n（结果已截断）" else body.ifBlank { "无返回内容" }
}

internal suspend fun CodexBackend.applyExtension(action: ExtensionAction, open: (String) -> Unit): String {
    val response = extensionRequest(action.method, action.params)
    return when (action.method) {
        "mcpServer/oauth/login" -> {
            val url = response.value("authorizationUrl")
            val uri = java.net.URI(url)
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null)
            open(url)
            "请在浏览器完成授权，返回后刷新状态。"
        }
        "skills/config/write" -> if (response["effectiveEnabled"] == action.params["enabled"]) "设置已生效" else "设置未生效，请检查策略。"
        "plugin/install" -> if (response.rows("appsNeedingAuth").isEmpty()) "已安装" else "已安装，部分应用仍需授权。"
        else -> "已卸载"
    }
}
