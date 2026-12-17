package com.aicode.feature.plugin.runtime

import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.plugin.domain.PluginHostException
import com.aicode.feature.plugin.domain.PluginHostPaths
import com.aicode.feature.plugin.domain.PluginManager
import com.aicode.feature.workspace.data.repository.WorkspaceRepository
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PluginPermissionService @Inject constructor(
    private val pluginManager: PluginManager,
    private val workspaceRepository: WorkspaceRepository,
    private val sessions: ChatSessionDao,
    private val externalSessionStore: ExternalSessionStore
) {
    suspend fun request(pluginId: String, params: JsonObject): JsonElement {
        pluginManager.ensureLoaded()
        pluginManager.plugins.value.firstOrNull { it.id == pluginId && it.isActive }
            ?: throw PluginHostException("PLUGIN_INACTIVE", "plugin is not active: $pluginId")
        val sessionId = required(params, "sessionId", 1024)
        required(params, "requestId", 256)
        required(params, "title", 200)
        required(params, "description", 4000)
        val operation = params["operation"] as? JsonObject
            ?: throw PluginHostException("PARAM_INVALID", "operation must be an object")
        required(operation, "kind", 100)
        val isExternalSession = sessionId.contains('|')
        if (isExternalSession) {
            if (externalSessionStore.findSession(sessionId)?.pluginId != pluginId) forbidden()
        } else {
            val activeWorkspace = workspaceRepository.current.value?.path
                ?.takeIf { it.isNotBlank() }
                ?: throw PluginHostException("WORKSPACE_UNAVAILABLE", "no active workspace")
            if (sessions.getById(sessionId)?.workspacePath != activeWorkspace) forbidden()
        }
        return buildJsonObject { put("decision", "deny") }
    }

    fun cancel(pluginId: String, params: JsonObject): JsonElement {
        required(params, "requestId", 256)
        return buildJsonObject { put("cancelled", false) }
    }

    private fun required(params: JsonObject, key: String, max: Int): String {
        val raw = params[key] as? JsonPrimitive
        if (raw?.isString != true) throw PluginHostException("PARAM_INVALID", "$key must be a string")
        val value = PluginHostPaths.requireString(params, key).trim()
        if (value.isEmpty() || value.length > max) throw PluginHostException("PARAM_INVALID", "$key has invalid length")
        return value
    }

    private fun forbidden(): Nothing = throw PluginHostException("SESSION_FORBIDDEN", "session is not available to this plugin")
}
