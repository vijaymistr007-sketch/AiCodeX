package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class CodexDynamicTools(
    pluginTools: List<JsonObject>, private val rootEnabled: Boolean = false, private val workspaceBound: Boolean = false
) {
    private val mcp = LinkedHashMap<String, McpDescriptor>()
    @Volatile var mcpLoaded = false
        private set

    private data class McpDescriptor(val server: String, val environment: String?, val tool: String, val spec: JsonObject)

    private val plugins = buildMap<String, JsonObject> {
        for (spec in pluginTools) {
            val name = spec.string("name") ?: continue
            if (!name.startsWith("plugin__") || spec.hasNamespace()) continue
            if (spec["inputSchema"] !is JsonObject || spec.string("description") == null) continue
            putIfAbsent(name, spec)
        }
    }
    val browserSpecs get() = JsonArray(listOf(CodexBrowserTool.spec))
    val specs get() = JsonArray(
        listOf(CodexBrowserTool.spec) +
            (if (workspaceBound) listOf(CodexWorkspaceRead.spec) else emptyList()) +
            (if (rootEnabled) listOf(CodexRootTool.spec) else emptyList()) +
            plugins.values + mcp.values.map { it.spec }
    )

    fun clearMcp() {
        mcp.clear()
        mcpLoaded = false
    }

    fun mcpFingerprint() = mcp.values.map { it.spec.toString() }.sorted().joinToString("\u0000")

    fun addMcpServers(value: JsonObject) {
        for (entry in (value["data"] as? JsonArray).orEmpty()) {
            val server = entry as? JsonObject ?: continue
            val serverName = server.string("name") ?: continue
            val environment = server.string("environmentId")?.takeIf { it.isNotBlank() }
            if (server.string("authStatus") == "notLoggedIn" ||
                server.string("runtimeStatus") in setOf("disabled", "failed", "cancelled", "authenticationRequired") ||
                !server.string("toolsError").isNullOrBlank()) continue
            val tools = server["tools"] as? JsonObject ?: continue
            for (toolEntry in tools) {
                val tool = toolEntry.value as? JsonObject ?: continue
                val toolName = toolEntry.key.takeIf { it.isNotBlank() } ?: continue
                if (!CodexMcpBridge.validNames(serverName, environment, toolName)) continue
                val name = mcpName(serverName, environment, toolName)
                val inputSchema = tool["inputSchema"] as? JsonObject ?: continue
                val description = tool.string("description") ?: "MCP tool $serverName/$toolName"
                val spec = buildJsonObject {
                    put("name", name)
                    put("description", description.take(4000))
                    put("inputSchema", inputSchema)
                }
                mcp.putIfAbsent(name, McpDescriptor(serverName, environment, toolName, spec))
            }
        }
        mcpLoaded = true
    }

    fun parse(requestId: String, params: JsonObject): CodexEvent? {
        val name = params.string("tool") ?: return null
        if (name == "browser") return CodexBrowserTool.parse(requestId, params)
        if (name == CodexRootTool.NAME) return if (rootEnabled) CodexRootTool.parse(requestId, params) else null
        val threadId = params.string("threadId")?.takeIf { it.isNotBlank() } ?: return null
        val arguments = params["arguments"] as? JsonObject ?: return null
        val turnId = params.string("turnId")
        if (!params.hasNamespace()) {
            if (name == CodexWorkspaceRead.NAME && workspaceBound && !turnId.isNullOrBlank()) {
                val path = arguments.string("path") ?: return null
                if (arguments.size != 1 || !CodexWorkspaceRead.validPath(path)) return null
                return CodexEvent.WorkspaceRead(threadId, requestId, path, turnId)
            }
            val descriptor = mcp[name]
            if (descriptor != null) return CodexEvent.McpCall(threadId, turnId, requestId,
                descriptor.server, descriptor.environment, descriptor.tool, arguments)
            if (name in plugins) return CodexEvent.PluginCall(threadId, requestId, name, arguments, turnId)
        }
        return null
    }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun mcpName(server: String, environment: String?, tool: String): String {
        val stable = "mcp__$server${environment?.let { "__${it}" }.orEmpty()}__$tool"
        val parts = listOfNotNull(server, environment, tool)
        val canonical = parts.all { "__" !in it && !it.startsWith('_') && !it.endsWith('_') }
        if (canonical && stable.matches(Regex("[A-Za-z0-9_-]{1,64}"))) return stable
        val identity = if (canonical) stable else parts.joinToString("\u0000")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
            .take(6).joinToString("") { "%02x".format(it) }
        val safe = stable.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return safe.take(50).trimEnd('_', '-') + "__" + digest
    }

    private fun JsonObject.hasNamespace() = this["namespace"]?.let { it != JsonNull } == true
}
