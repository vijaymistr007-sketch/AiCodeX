package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.domain.codex.CodexApprovalDecision
import com.aicode.feature.agent.domain.codex.CodexApprovalManager
import com.aicode.feature.agent.domain.codex.CodexEvent
import com.aicode.feature.agent.domain.codex.CodexSession
import com.aicode.feature.agent.domain.codex.PendingCodexApproval
import com.aicode.feature.agent.domain.container.ExecutionBackendRegistry
import com.aicode.feature.agent.domain.session.MessagePersistenceUseCase
import com.aicode.feature.agent.domain.session.SessionUseCase
import com.aicode.feature.agent.presentation.AgentAttachment
import com.aicode.feature.agent.presentation.MessageRole
import com.aicode.feature.plugin.domain.InstalledPlugin
import com.aicode.feature.plugin.domain.PluginManager
import com.aicode.feature.plugin.domain.PluginTool
import com.aicode.feature.plugin.runtime.PluginRuntimeManager
import com.aicode.feature.workspace.data.repository.WorkspaceRepository
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private val pluginApprovalIds = AtomicLong(-1L)
private val invalidName = Regex("[^a-zA-Z0-9_-]")

internal fun codexPluginName(pluginId: String, localId: String): String {
    val name = invalidName.replace("plugin__${pluginId}__${localId}", "_")
    if (name.length <= 64) return name
    val hash = MessageDigest.getInstance("SHA-1").digest(name.toByteArray()).take(4)
        .joinToString("") { "%02x".format(it) }
    return name.take(54).trimEnd('_', '-') + "__" + hash
}

internal fun PluginTool.codexSpec(): JsonObject = buildJsonObject {
    val language = Locale.getDefault().toLanguageTag()
    put("name", codexPluginName(pluginId, localId))
    put("description", description.resolve(language).ifBlank { title.resolve(language) })
    put("inputSchema", inputSchema)
}

private data class Entry(val plugin: InstalledPlugin, val tool: PluginTool)
private data class Reply(
    val text: String,
    val success: Boolean = false,
    val attachments: List<AgentAttachment> = emptyList(),
    val image: String? = null
)

class CodexPluginBridge @Inject constructor(
    private val plugins: PluginManager,
    private val runtime: PluginRuntimeManager,
    private val approvals: CodexApprovalManager,
    private val sessions: SessionUseCase,
    private val workspaces: WorkspaceRepository,
    private val messages: MessagePersistenceUseCase
) {
    private val sessionApprovals = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun active(): Map<String, Entry> {
        plugins.ensureLoaded()
        return plugins.plugins.value.filter { it.isActive }.flatMap { plugin ->
            plugin.content.tools.filter { it.pluginId == plugin.id }.map { Entry(plugin, it) }
        }.groupBy { codexPluginName(it.plugin.id, it.tool.localId) }
            .filterValues { it.size == 1 }.mapValues { it.value.single() }
    }

    suspend fun tools(): List<JsonObject> = withContext(Dispatchers.IO) {
        active().values.map { it.tool.codexSpec() }
    }

    suspend fun handle(sessionId: String, event: CodexEvent.PluginCall, codex: CodexSession) {
        val failure = Reply("插件工具调用失败")
        val reply = try {
            withContext(Dispatchers.IO) { execute(sessionId, event, codex) }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            failure
        } catch (_: Exception) {
            failure
        }
        try {
            messages.persist(
                sessionId, MessageRole.TOOL, reply.text,
                toolCallId = UUID.randomUUID().toString(),
                toolName = event.name.takeIf { it.startsWith("plugin__") && it.length <= 64 && !invalidName.containsMatchIn(it) } ?: "plugin",
                toolArgs = "{}", attachments = reply.attachments,
                isError = !reply.success, isContextExcluded = true
            )
            messages.invalidateHistory(sessionId)
        } finally {
            codex.respondPlugin(event.requestId, reply.success, reply.text, reply.image)
        }
    }

    private suspend fun execute(sessionId: String, event: CodexEvent.PluginCall, codex: CodexSession): Reply {
        val stale = Reply("插件工具或工作区已失效")
        val workspace = workspaces.activeWorkspace() ?: return stale
        if (!workspace.available || workspace.backendId != ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID) return stale
        val entry = active()[event.name] ?: return stale
        val tool = entry.tool
        suspend fun valid(): Boolean {
            val session = sessions.getSessionById(sessionId) ?: return false
            return session.workspacePath == workspace.path &&
                (session.workspaceRef == workspace.ref || (session.backendInstanceId == null && session.workspaceId == null)) &&
                event.threadId.isNotBlank() && codex.isRelatedThread(event.threadId) &&
                workspaces.activeWorkspace() == workspace && active()[event.name]?.plugin === entry.plugin
        }
        if (!valid()) return stale
        val decision = if (sessionApprovals.contains(sessionId)) CodexApprovalDecision.ACCEPT_FOR_SESSION else approvals.awaitApproval(PendingCodexApproval(
            id = kotlinx.serialization.json.JsonPrimitive(pluginApprovalIds.getAndDecrement()), sessionId = sessionId,
            method = "plugin/tool/requestApproval", title = "允许本次插件调用？",
            detail = "${entry.plugin.id} / ${tool.localId}\n${event.arguments}"
        ))
        if (decision == CodexApprovalDecision.ACCEPT_FOR_SESSION) sessionApprovals.add(sessionId)
        if (decision != CodexApprovalDecision.ACCEPT && decision != CodexApprovalDecision.ACCEPT_FOR_SESSION) {
            return Reply("已拒绝插件调用")
        }
        if (!valid()) return stale
        val result = runtime.invoke(tool.pluginId, entry.plugin.record.version, tool.runtime, tool.handler, event.arguments)
        if (!valid()) return stale
        check(!codexPluginError(result))
        val files = codexPluginMedia(result, File(workspace.path))
        val preview = files.firstOrNull { it.isImage && it.sizeBytes <= 4L * 1024 * 1024 }?.let {
            val bytes = Files.newInputStream(File(it.localPath).toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
                ByteArray(it.sizeBytes.toInt()).also { data -> java.io.DataInputStream(input).readFully(data) }
            }
            "data:${it.mimeType};base64,${Base64.getEncoder().encodeToString(bytes)}"
        }
        if (!valid()) return stale
        return Reply((result as? JsonPrimitive)?.content ?: result.toString(), true, files, preview)
    }
}

internal fun codexPluginError(result: JsonElement): Boolean {
    if (result !is JsonObject) return false
    return result["error"]?.let { it != JsonNull && it != JsonPrimitive(false) } == true ||
        result["success"] == JsonPrimitive(false) || result["ok"] == JsonPrimitive(false) ||
        result["isError"] == JsonPrimitive(true) ||
        (result["status"] as? JsonPrimitive)?.content?.lowercase() in setOf("error", "failed", "failure")
}

private val mediaTypes = mapOf(
    "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp",
    "gif" to "image/gif", "mp4" to "video/mp4", "webm" to "video/webm", "mov" to "video/quicktime",
    "mp3" to "audio/mpeg", "wav" to "audio/wav", "m4a" to "audio/mp4", "ogg" to "audio/ogg"
)

internal fun codexPluginMedia(result: JsonElement, root: File): List<AgentAttachment> {
    if (!root.isAbsolute || root.parent == null || !root.isDirectory || root.canonicalFile != root) return emptyList()
    val files = linkedMapOf<String, AgentAttachment>()
    val mediaKeys = setOf("path", "paths", "filepath", "outputpath", "imagepath", "videopath", "audiopath", "image", "images", "video", "videos", "audio", "files", "media", "attachments")
    fun visit(value: JsonElement, depth: Int, media: Boolean) {
        if (depth > 8 || files.size >= 10) return
        when (value) {
            is JsonArray -> value.forEach { visit(it, depth + 1, media) }
            is JsonObject -> value.forEach { (key, item) ->
                visit(item, depth + 1, key.lowercase().replace("_", "") in mediaKeys)
            }
            is JsonPrimitive -> {
                if (!media || !value.isString || value.content.length > 2048) return
                val path = value.content.removePrefix("~/workspace/").removePrefix("/root/workspace/")
                    .removePrefix(root.path + "/")
                val mime = mediaTypes[path.substringAfterLast('.', "").lowercase()] ?: return
                if (path.any { it.isISOControl() || it in "\\:~" }) return
                var file = root
                for (part in path.split('/')) {
                    if (part.isBlank() || part.startsWith('.')) return
                    file = File(file, part)
                    if (Files.isSymbolicLink(file.toPath())) return
                }
                if (!file.isFile || !file.canRead() || file.canonicalFile != file) return
                val size = file.length()
                if (size !in 1L..100L * 1024 * 1024) return
                files[path] = AgentAttachment(file.name, "~/workspace/$path", file.path, mime, size, mime.startsWith("image/"))
            }
        }
    }
    visit(result, 0, true)
    return files.values.toList()
}
