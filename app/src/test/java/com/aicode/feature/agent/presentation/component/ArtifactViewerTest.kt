package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.presentation.AgentAttachment
import com.aicode.feature.agent.presentation.AgentUIMessage
import com.aicode.feature.agent.presentation.MessageRole
import com.aicode.feature.agent.presentation.StreamingAssistantMessage
import org.junit.Assert.assertTrue
import com.aicode.feature.agent.presentation.run.codexArtifacts
import com.aicode.feature.agent.presentation.run.validateCodexUploads
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtifactViewerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun persistedAttachmentOnlyMessageReplacesMatchingStream() {
        val file = AgentAttachment("a.pdf", "~/workspace/a.pdf", "/project/a.pdf", "application/pdf", 3, false)
        val message = AgentUIMessage("a1", MessageRole.ASSISTANT, "", attachments = listOf(file))
        val stream = StreamingAssistantMessage("s1", "a1", content = "working")
        val messages = listOf(AgentUIMessage("u1", MessageRole.USER, "generate"), message)
        val items = flattenChatProcesses(buildChatItems(messages, emptyMap(), activeTurnKey = "turn:u1"))
        assertTrue(message.rendersActionRow())
        assertEquals(listOf(file), items.single { it.key == "a1" && it.isChunkFooter }.message.attachments)
        assertTrue(reconcileStreamingAssistants(listOf(stream), stream, messages, "s1").isEmpty())
    }

    @Test fun htmlSandboxAllowsOnlyItsMainDocumentAndDataImages() {
        assertTrue(isAllowedHtmlPreviewRequest(true, "data:text/html;charset=utf-8;base64,PHN2Zz4="))
        assertTrue(isAllowedHtmlPreviewRequest(false, "data:image/png;base64,aGVsbG8="))
        assertFalse(isAllowedHtmlPreviewRequest(false, "https://example.com/image.png"))
        assertFalse(isAllowedHtmlPreviewRequest(false, "data:text/html;base64,PHN2Zz4="))
        assertTrue(isAllowedHtmlPreviewRequest(false, "data:image/svg+xml;base64,PHN2Zz4="))
        assertFalse(isAllowedHtmlPreviewRequest(true, "https://example.com/page.html"))
        assertFalse(isAllowedHtmlPreviewRequest(true, "data:text/htmlx;base64,PHN2Zz4="))
    }

    @Test fun htmlPreviewKeepsInlineScriptsInsideAnIsolatedFrame() {
        val source = """<meta http-equiv="refresh" content="1"><iframe src="file:///x"></iframe>
            <button onclick="start()">Run</button><script src="https://example.org/external.js"></script>
            <script>function start(){window.s = '\"></iframe><b>example</b>'; requestAnimationFrame(start)}</script>"""
        val page = org.jsoup.Jsoup.parse(htmlPreviewDocument(source))
        val frame = page.select("iframe").single()
        assertEquals("allow-scripts", frame.attr("sandbox"))
        assertTrue(page.select("script,b").isEmpty())
        val doc = org.jsoup.Jsoup.parse(frame.attr("srcdoc"))
        assertTrue(doc.select("iframe,script[src],meta[http-equiv=refresh]").isEmpty())
        val scripts = doc.select("script")
        assertEquals(2, scripts.size)
        assertTrue(scripts.last()!!.data().contains("requestAnimationFrame(start)"))
        assertEquals("start()", doc.select("button").single().attr("onclick"))
        val csp = doc.select("meta[http-equiv=Content-Security-Policy]").single().attr("content")
        for (rule in listOf("default-src 'none'", "connect-src 'none'", "form-action 'none'", "frame-src 'none'")) {
            assertTrue(rule, csp.contains(rule))
        }
    }

    @Test fun htmlPreviewStartsFrameFallbackInsideSandboxBeforePageScripts() {
        val source = """<head><script>requestAnimationFrame(draw)</script></head>
            <svg viewBox="0 0 80 40"><g id="moving"><path d="M0 0L80 40"/></g></svg>"""
        val outer = org.jsoup.Jsoup.parse(htmlPreviewDocument(source))
        assertTrue(outer.select("script").isEmpty())
        val inner = org.jsoup.Jsoup.parse(outer.select("iframe").single().attr("srcdoc"))
        val head = inner.head().children()
        assertEquals("Content-Security-Policy", head[0].attr("http-equiv"))
        assertTrue(head[1].data().contains("window.cancelAnimationFrame"))
        assertEquals("requestAnimationFrame(draw)", head[2].data())
        assertEquals("M0 0L80 40", inner.select("svg #moving path").single().attr("d"))
    }

    @Test fun htmlPreviewRemovesSvgFiltersForWebViewCompatibility() {
        val source = """<svg><defs><filter id="shadow"><feGaussianBlur stdDeviation="2"/></filter></defs>
            <g id="scene" filter="url(#shadow)"><path id="body" d="M0 0L10 10"/></g></svg>"""
        val outer = org.jsoup.Jsoup.parse(htmlPreviewDocument(source))
        val inner = org.jsoup.Jsoup.parse(outer.select("iframe").single().attr("srcdoc"))
        assertTrue(inner.select("#scene").single().hasAttr("id"))
        assertFalse(inner.select("#scene").single().hasAttr("filter"))
        assertTrue(inner.select("#body").single().hasAttr("d"))
    }

    @Test fun explicitlyOfferOnlyTheUpdatedHtmlAtTheOriginalPath() {
        val root = temp.newFolder("workspace").canonicalFile
        val file = File(root, "demo.html").apply { writeText("1") }
        val original = codexArtifacts("", root.path, listOf(file.name)).single()
        val time = file.lastModified()
        assertNull(updatedHtmlArtifact(root.path, original, time))
        file.writeText("new version")
        assertNull(validatedArtifact(root.path, original, time))
        assertEquals(original.copy(sizeBytes = file.length()), updatedHtmlArtifact(root.path, original, time))
        assertNull(updatedHtmlArtifact(root.path, original.copy(localPath = "/foreign/demo.html"), time))
        Files.move(file.toPath(), File(root, "moved.html").toPath())
        assertNull(updatedHtmlArtifact(root.path, original, time))
    }

    @Test fun validatesGeneratedAndLinkedTypesWithOriginalNames() {
        val root = temp.newFolder("project").canonicalFile
        for (ext in listOf("png", "HTML", "pdf", "docx", "xlsx", "pptx", "zip", "kt", "txt")) {
            val file = File(root, "报告 (1)+.$ext").apply { writeText("sample") }
            val item = codexArtifacts("[file](<${file.name}>)", root.path).single()
            assertEquals(file, validatedArtifact(root.path, item, file.lastModified()))
        }
    }

    @Test fun jpegUsesOriginalWorkspaceFileForSendingAndPreview() {
        val root = temp.newFolder("project").canonicalFile
        val file = File(root, ".aicode/attachments/690687.jpg")
        file.parentFile.mkdirs()
        file.writeBytes(ByteArray(661 * 1024))
        val path = "~/workspace/.aicode/attachments/${file.name}"
        val image = AgentImage("image/jpeg", "AQID", path)
        val uploaded = UploadedWorkspaceFile(file.name, path, file.path, image.mimeType, file.length(), image)
        val pending = listOf(uploaded.toPendingAttachment())
        val items = pending.toAgentAttachments()
        val images = pending.toAgentImages()
        val recorded = file.lastModified()
        validateCodexUploads(items, images, root.path)
        assertEquals(file, validatedArtifact(root.path, items.single(), recorded, upload = true))
        assertNull(validatedArtifact(root.path, items.single(), recorded - 1, upload = true))
        val alias = Files.createSymbolicLink(root.toPath().resolveSibling("alias"), root.toPath())
        val linked = items.single().copy(localPath = alias.resolve(".aicode/attachments/${file.name}").toString())
        assertNull(validatedArtifact(alias.toString(), linked, recorded, upload = true))
        assertThrows(IllegalArgumentException::class.java) {
            validateCodexUploads(items, listOf(image.copy(path = "~/workspace/other.jpg")), root.path)
        }
        Files.move(file.toPath(), file.toPath().resolveSibling("moved.jpg"))
        assertThrows(IllegalArgumentException::class.java) { validateCodexUploads(items, images, root.path) }
        assertNull(validatedArtifact(root.path, items.single(), recorded, upload = true))
    }

    @Test fun localUploadsRequireUserRoleAndExactWorkspaceMetadata() {
        val root = temp.newFolder("project").canonicalFile
        val folder = File(root, ".aicode/attachments").apply { mkdirs() }
        val other = temp.newFolder("other").canonicalFile
        for ((name, mime) in listOf("图.png" to "image/png", "说明.txt" to "text/plain", "a.pdf" to "application/pdf",
            "文档.doc" to "application/msword", "page.html" to "text/html")) {
            val file = File(folder, name).apply { writeText("abc") }
            val item = AgentAttachment(name, "~/workspace/.aicode/attachments/$name", file.path, mime, 3, name.endsWith("png"))
            assertEquals(file, validatedArtifact(root.path, item, file.lastModified(), upload = true))
            assertNull(validatedArtifact(root.path, item, Long.MAX_VALUE))
            assertNull(validatedArtifact(other.path, item, Long.MAX_VALUE, upload = true))
            for (changed in listOf(item.copy(sizeBytes = 2), item.copy(externalSessionId = "stale"),
                item.copy(containerPath = "~/workspace/$name"), item.copy(localPath = File(other, name).path))) {
                assertNull(validatedArtifact(root.path, changed, Long.MAX_VALUE, upload = true))
            }
        }
    }

    @Test fun uploadsRejectSensitiveNamesAndSwappedDirectory() {
        val root = temp.newFolder("project").canonicalFile
        val folder = File(root, ".aicode/attachments").apply { mkdirs() }
        fun upload(name: String): AgentAttachment {
            val file = File(folder, name).apply { writeText("abc") }
            return AgentAttachment(name, "~/workspace/.aicode/attachments/$name", file.path, "text/plain", 3, false)
        }
        for (name in listOf(".hidden.txt", "api-key.txt", "token.txt", "密码.txt")) {
            assertNull(validatedArtifact(root.path, upload(name), Long.MAX_VALUE, upload = true))
        }
        val item = upload("report.txt")
        val moved = Files.move(folder.toPath(), root.toPath().resolve("moved"))
        Files.createSymbolicLink(folder.toPath(), moved)
        assertNull(validatedArtifact(root.path, item, Long.MAX_VALUE, upload = true))
    }

    @Test fun rejectsDifferentWorkspaceAndForgedMetadata() {
        val root = temp.newFolder("project").canonicalFile
        val other = temp.newFolder("project-copy").canonicalFile
        val file = File(root, "document.pdf").apply { writeText("abc") }
        val second = File(other, file.name).apply { writeText("def") }
        val item = codexArtifacts("[pdf](document.pdf)", root.path).single()
        assertNull(validatedArtifact(other.path, item, Long.MAX_VALUE))
        for (changed in listOf(
            item.copy(localPath = second.path),
            item.copy(containerPath = "~/workspace/../project-copy/document.pdf"),
            item.copy(fileName = "other.pdf"),
            item.copy(isImage = true),
            item.copy(mimeType = "text/html"),
            item.copy(sizeBytes = 1),
            item.copy(externalSessionId = "unbound")
        )) assertNull(validatedArtifact(root.path, changed, Long.MAX_VALUE))
    }

    @Test fun rejectsSensitiveAndHiddenPathsEvenWithMatchingMetadata() {
        val root = temp.newFolder("project").canonicalFile
        for (path in listOf("api-key.txt", "secrets/output.txt", ".config/report.txt", "id_rsa.txt")) {
            val file = File(root, path).apply { parentFile.mkdirs(); writeText("abc") }
            val item = AgentAttachment(file.name, "~/workspace/$path", file.path, "text/plain", file.length(), false)
            assertNull(validatedArtifact(root.path, item, Long.MAX_VALUE))
        }
    }

    @Test fun rejectsReplacedFileAndLinkedParentAfterMessageWasRecorded() {
        val root = temp.newFolder("project").canonicalFile
        val folder = File(root, "out").apply { mkdir() }
        val file = File(folder, "page.html").apply { writeText("abc") }
        val item = codexArtifacts("[page](out/page.html)", root.path).single()
        val recorded = file.lastModified()
        file.writeText("def")
        check(file.setLastModified(recorded + 60_000))
        assertNull(validatedArtifact(root.path, item, recorded))
        val moved = Files.move(folder.toPath(), root.toPath().resolve("renamed"))
        assertNull(validatedArtifact(root.path, item, Long.MAX_VALUE))
        Files.createSymbolicLink(folder.toPath(), moved)
        assertNull(validatedArtifact(root.path, item, Long.MAX_VALUE))
    }
}
