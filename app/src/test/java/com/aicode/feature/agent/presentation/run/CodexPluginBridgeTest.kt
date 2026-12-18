package com.aicode.feature.agent.presentation.run

import com.aicode.feature.plugin.domain.LocalizedText
import com.aicode.feature.plugin.domain.PluginRuntime
import com.aicode.feature.plugin.domain.PluginTool
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CodexPluginBridgeTest {
    @get:Rule val temp = TemporaryFolder()

    private val token = listOf("workspace")
    private val scope = PluginApprovalScope(PluginWorkspaceIdentity(token), "session", "thread", "plugin", "1", "tool",
        pluginArgumentFingerprint(Json.parseToJsonElement("""{"nested":["private-value",1]}""")))

    @Test fun ordinaryPluginCallsFollowCurrentAutoApprovalSetting() {
        val args = buildJsonObject { put("prompt", "preview") }
        assertFalse(canAutoApprovePlugin(false, "generate-image", args))
        assertTrue(canAutoApprovePlugin(true, "generate-image", args))
        assertFalse(canAutoApprovePlugin(false, "generate-image", args))
    }

    @Test fun autoApprovalExcludesUserInteractionAndCredentialArguments() {
        for (tool in listOf("ask_user_question", "requestUserInput", "request_credentials", "login", "handoff")) {
            assertFalse(canAutoApprovePlugin(true, tool, buildJsonObject {}))
        }
        for (args in listOf(
            """{"action":"handoff"}""", """{"items":[{"api_key":"example"}]}""",
            """{"brmToken":"example"}""", """{"headers":{"Authorization":"example"}}"""
        )) assertFalse(canAutoApprovePlugin(true, "invoke", Json.parseToJsonElement(args).jsonObject))
    }

    @Test fun approvalRequiresExactScopeAndInstanceEvenForEqualPlugins() {
        val cache = PluginApprovalCache()
        val plugin = listOf("plugin")
        cache.grant(scope, plugin)
        assertTrue(cache.allows(scope.copy(workspaceToken = PluginWorkspaceIdentity(token)), plugin))
        assertFalse(cache.allows(scope, listOf("plugin")))
        for (other in listOf(
            scope.copy(workspaceToken = PluginWorkspaceIdentity(listOf("workspace"))), scope.copy(sessionId = "another"),
            scope.copy(threadId = "child"), scope.copy(pluginId = "other"),
            scope.copy(version = "2"), scope.copy(toolId = "other"),
            scope.copy(fingerprint = pluginArgumentFingerprint(Json.parseToJsonElement("""{"nested":["private-value","1"]}""")))
        )) assertFalse(cache.allows(other, plugin))
        assertFalse(scope.toString().contains("private-value"))
    }

    @Test fun approvalNamesChildAndScopeWithoutArgumentsOrDigest() {
        val detail = scope.approvalDetail("子线程")
        for (label in listOf("子线程", "thread", "plugin", "tool", "工作区", "版本", "相同的参数")) {
            assertTrue(detail.contains(label))
        }
        assertFalse(detail.contains("private-value"))
        assertFalse(detail.contains(scope.fingerprint))
    }

    @Test fun pruningAndEvictionRequireNewApproval() {
        val cache = PluginApprovalCache()
        val plugin = Any()
        cache.grant(scope, plugin)
        cache.prune { _, instance -> instance !== plugin }
        assertFalse(cache.allows(scope, plugin))
        repeat(129) { cache.grant(scope.copy(sessionId = it.toString()), plugin) }
        assertFalse(cache.allows(scope.copy(sessionId = "0"), plugin))
        assertTrue(cache.allows(scope.copy(sessionId = "128"), plugin))
        cache.prune { key, _ -> key.workspaceToken == PluginWorkspaceIdentity(Any()) }
        assertFalse(cache.allows(scope.copy(sessionId = "128"), plugin))
    }

    @Test fun specPreservesSchemaAndUsesLocalizedTitleFallback() {
        val dir = temp.newFolder()
        val schema = Json.parseToJsonElement("""{"type":"object","required":["prompt"]}""").jsonObject
        val tool = PluginTool(
            "test.media", "generate-image", LocalizedText(mapOf("default" to "生成图片")),
            LocalizedText(mapOf("default" to "")), schema, "generate",
            PluginRuntime("test.media", "javascript", dir, File(dir, "main.js"), emptyList())
        )
        assertEquals(buildJsonObject {
            put("name", "plugin__test_media__generate-image")
            put("description", "生成图片")
            put("inputSchema", schema)
        }, tool.codexSpec())
    }

    @Test fun longNamesKeepDistinctSuffixes() {
        val prefix = "x".repeat(90)
        val name = codexPluginName(prefix, "a")
        assertEquals(64, name.length)
        assertEquals(name, codexPluginName(prefix, "a"))
        assertNotEquals(name, codexPluginName(prefix, "b"))
    }

    @Test fun errorsAreClassifiedBeforeReadingOutput() {
        for (flag in listOf("\"status\":\"error\"", "\"success\":false", "\"ok\":false", "\"isError\":true", "\"error\":\"secret\"")) {
            assertTrue(codexPluginError(Json.parseToJsonElement("{$flag}")))
        }
        assertFalse(codexPluginError(Json.parseToJsonElement("""{"success":true,"error":null}""")))
    }

    @Test fun resolvesAndDeduplicatesWorkspaceMediaOnly() {
        val root = temp.newFolder().canonicalFile
        File(root, "a.png").writeText("image")
        File(root, "b.mp4").writeText("video")
        File(root, "c.wav").writeText("audio")
        val result = Json.parseToJsonElement("""{"data":{"image_path":"~/workspace/a.png","files":["a.png","/root/workspace/b.mp4",{"path":"c.wav"}]}}""")
        val media = codexPluginMedia(result, root)
        assertEquals(listOf("image/png", "video/mp4", "audio/wav"), media.map { it.mimeType })
        assertEquals(listOf(true, false, false), media.map { it.isImage })
    }

    @Test fun refusesTraversalSymlinksAndUnrelatedText() {
        val root = temp.newFolder().canonicalFile
        val outside = temp.newFile("outside.jpg").canonicalFile.apply { writeText("outside") }
        Files.createSymbolicLink(File(root, "link.jpg").toPath(), outside.toPath())
        File(root, "local.jpg").writeText("local")
        val result = buildJsonObject {
            put("message", "local.jpg")
            put("paths", JsonArray(listOf("../outside.jpg", outside.path, "link.jpg").map { JsonPrimitive(it) }))
        }
        assertTrue(codexPluginMedia(result, root).isEmpty())
    }
}
