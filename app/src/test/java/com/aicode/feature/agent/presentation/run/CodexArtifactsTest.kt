package com.aicode.feature.agent.presentation.run

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CodexArtifactsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun linksProduceOrderedLocalMetadataOnly() {
        val root = temp.newFolder("work").canonicalFile
        val page = File(root, "网页 1.HTML").apply { writeText("html") }
        val doc = File(root, "out/a+b.pdf").apply { parentFile.mkdirs(); writeText("pdf") }
        val links = "[网页](~/workspace/网页%201.HTML#top) [重复](${page.path}) [文档](./out/a+b.pdf) [重复](/root/workspace/out/a+b.pdf)"
        val files = codexArtifacts(links, root.path)
        assertEquals(listOf(page.path, doc.path), files.map { it.localPath })
        assertEquals(listOf("text/html", "application/pdf"), files.map { it.mimeType })
        assertEquals("~/workspace/out/a+b.pdf", files.last().containerPath)
        assertEquals(4L, files.first().sizeBytes)
        assertFalse(files.any { it.isImage })
    }

    @Test fun rejectsUnsafeSensitiveAndNonDocumentTargets() {
        val root = temp.newFolder("work").canonicalFile
        val outside = temp.newFile("work-other.pdf").apply { writeText("x") }
        val denied = listOf(".env.txt", "keys.csv", "api-key.md", "private/a.html", ".git/a.pdf", "a.kt", "a.png")
        denied.forEach { File(root, it).apply { parentFile.mkdirs(); writeText("x") } }
        File(root, "ok.md").writeText("x")
        File(root, "folder.pdf").mkdir()
        Files.createSymbolicLink(File(root, "alias.pdf").toPath(), outside.toPath())
        Files.createSymbolicLink(File(root, "dir").toPath(), root.parentFile.toPath())
        val paths = denied + listOf(outside.path, "../work-other.pdf", "%2e%2e/work-other.pdf", "alias.pdf",
            "dir/work-other.pdf", "folder.pdf", "missing.pdf", "https://example.invalid/ok.md", "file://${outside.path}")
        val body = paths.joinToString { "[x]($it)" } + " ![x](ok.md)"
        assertTrue(codexArtifacts(body, root.path).isEmpty())
        assertTrue(codexArtifacts("[x](ok.md)", "").isEmpty())
    }

    @Test fun limitsCountAfterDeduplication() {
        val root = temp.newFolder("work").canonicalFile
        val body = (1..12).joinToString { File(root, "$it.md").writeText("x"); "[x]($it.md) [x]($it.md)" }
        assertEquals((1..10).map { "$it.md" }, codexArtifacts(body, root.path).map { it.fileName })
    }
}
