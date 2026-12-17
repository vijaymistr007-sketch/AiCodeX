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
