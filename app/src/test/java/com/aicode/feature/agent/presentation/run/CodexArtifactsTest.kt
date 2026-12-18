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

    @Test fun rejectsUnsafeSensitiveAndUnsupportedTargets() {
        val root = temp.newFolder("work").canonicalFile
        val outside = temp.newFile("work-other.pdf").apply { writeText("x") }
        val denied = listOf(".env.txt", "keys.csv", "api-key.md", "private/a.html", ".git/a.pdf", "a.apk", "a.svg", "google-services.json", "token.kt", "secret.png")
        denied.forEach { File(root, it).apply { parentFile.mkdirs(); writeText("x") } }
        File(root, "ok.md").writeText("x")
        File(root, "folder.pdf").mkdir()
        Files.createSymbolicLink(File(root, "alias.pdf").toPath(), outside.toPath())
        Files.createSymbolicLink(File(root, "dir").toPath(), root.parentFile.toPath())
        val paths = denied + listOf(outside.path, "../work-other.pdf", "%2e%2e/work-other.pdf", "alias.pdf",
            "dir/work-other.pdf", "folder.pdf", "missing.pdf", "https://example.invalid/ok.md", "file://${outside.path}")
        val body = paths.joinToString { "[x]($it)" } + " ![x](ok.md)"
        assertTrue(codexArtifacts(body, root.path, paths).isEmpty())
        assertTrue(codexArtifacts("[x](ok.md)", "").isEmpty())
    }

    @Test fun emptyReplyUsesOnlyGeneratedDocumentsAndImages() {
        val root = temp.newFolder("work").canonicalFile
        val names = listOf("展示 (1).html", "图+1.PNG", "a.kt", "a.zip", "a.mp4", "other.pdf")
        names.forEach { File(root, it).writeText("x") }
        val paths = listOf("~/workspace/${names.first()}", "/root/workspace/${names[1]}") + names.take(5)
        val files = codexArtifacts("", root.path, paths)
        assertEquals(names.take(2), files.map { it.fileName })
        assertEquals(listOf(false, true), files.map { it.isImage })
        assertEquals(listOf("text/html", "image/png"), files.map { it.mimeType })
        assertTrue(codexArtifacts("echo other.pdf", root.path).isEmpty())
    }

    @Test fun localLinksHandleTitlesParenthesesAndFileUris() {
        val root = temp.newFolder("work").canonicalFile
        val names = listOf("图 片(一).WeBP", "网页 (二(1)).html", "图(三).jpg", "补充.pdf")
        names.forEach { File(root, it).writeText("x") }
        val body = """![图](<file:///root/workspace/图%20片(一).WeBP> "预览")
            [网页](网页 (二(1)).html) [图](./图\(三\).jpg)"""
        val files = codexArtifacts(body, root.path, names.reversed())
        assertEquals(names, files.map { it.fileName })
        assertEquals(listOf(true, false, true, false), files.map { it.isImage })
        assertEquals(listOf("image/webp", "text/html", "image/jpeg", "application/pdf"), files.map { it.mimeType })
    }

    @Test fun mediaArchivesAndSourceRequireLinks() {
        val root = temp.newFolder("work").canonicalFile
        val names = listOf("a.kt", "a.zip", "a.mp3", "a.mp4", "a.png")
        val body = names.joinToString { File(root, it).writeText("x"); "[x]($it)" }
        val files = codexArtifacts(body, root.path)
        assertEquals(names, files.map { it.fileName })
        assertEquals(listOf("text/plain", "application/zip", "audio/mpeg", "video/mp4", "image/png"), files.map { it.mimeType })
        assertTrue(files.last().isImage)
        assertTrue(codexArtifacts("", root.path, names.dropLast(1)).isEmpty())
    }

    @Test fun rejectsInvalidUrisEmptyOversizedAndSymlinkedImages() {
        val root = temp.newFolder("work").canonicalFile
        val image = File(root, "ok.png").apply { writeText("x") }
        Files.createSymbolicLink(File(root, "alias.png").toPath(), image.toPath())
        File(root, "empty.png").createNewFile()
        java.io.RandomAccessFile(File(root, "large.png"), "rw").use { it.setLength(100L * 1024 * 1024 + 1) }
        val paths = listOf("alias.png", "empty.png", "large.png", "file://host/root/workspace/ok.png",
            "file:///root/workspace/%2e%2e/ok.png", "//host/ok.png", "https://host/ok.png", "bad%zz.png")
        assertTrue(codexArtifacts(paths.joinToString { "![x]($it)" }, root.path, paths).isEmpty())
    }

    @Test fun limitsCountAfterDeduplication() {
        val root = temp.newFolder("work").canonicalFile
        val body = (1..12).joinToString { File(root, "$it.md").writeText("x"); "[x]($it.md) [x]($it.md)" }
        val expected = (1..10).map { "$it.md" }
        assertEquals(expected, codexArtifacts(body, root.path).map { it.fileName })
        assertEquals(expected, codexArtifacts("[x](1.md)", root.path, (1..12).map { "$it.md" }).map { it.fileName })
    }
}
