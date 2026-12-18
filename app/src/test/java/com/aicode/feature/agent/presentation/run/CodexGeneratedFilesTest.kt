package com.aicode.feature.agent.presentation.run

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CodexGeneratedFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun findsNewNestedOutputsWithHtmlFirst() {
        val root = temp.newFolder("work").canonicalFile
        val files = CodexGeneratedFiles(root.path)
        val paths = listOf("output/site/示例 1.HTML", "report.pdf", "images/a.png", "output/site/b.webp")
        paths.reversed().forEach { File(root, it).apply { parentFile.mkdirs(); writeText("x") } }
        assertEquals(paths, files.changedPaths())
        val delivered = codexArtifacts("", root.path, files.changedPaths())
        assertEquals(paths, delivered.map { it.containerPath.removePrefix("~/workspace/") })
    }

    @Test fun detectsRewritesAndIgnoresUnchangedOrDeletedFiles() {
        val root = temp.newFolder("work").canonicalFile
        val page = File(root, "out/index.htm").apply { parentFile.mkdirs(); writeText("old") }
        val sheet = File(root, "report.csv").apply { writeText("a") }
        val removed = File(root, "removed.txt").apply { writeText("x") }
        File(root, "existing.png").writeText("old")
        val modified = Files.getLastModifiedTime(page.toPath())
        val files = CodexGeneratedFiles(root.path)
        assertTrue(files.changedPaths().isEmpty())
        page.writeText("new")
        Files.setLastModifiedTime(page.toPath(), FileTime.fromMillis(modified.toMillis() + 10000))
        sheet.appendText(",b")
        Files.delete(removed.toPath())
        assertEquals(listOf("out/index.htm", "report.csv"), files.changedPaths())
    }

    @Test fun skipsLinksExcludedTreesSensitiveAndInvalidFiles() {
        val root = temp.newFolder("work").canonicalFile
        val outside = temp.newFolder("outside").canonicalFile
        val target = File(outside, "page.html").apply { writeText("x") }
        val files = CodexGeneratedFiles(root.path)
        Files.createSymbolicLink(File(root, "alias.html").toPath(), target.toPath())
        Files.createSymbolicLink(File(root, "reports").toPath(), outside.toPath())
        listOf(".git", "cache", "node_modules", "src", "build", "private", "credentials").forEach {
            File(root, "$it/page.html").apply { parentFile.mkdirs(); writeText("x") }
        }
        listOf(".hidden.md", "api-key.csv", "token.txt", "script.py", "image.svg").forEach { File(root, it).writeText("x") }
        File(root, "empty.pdf").createNewFile()
        File(root, "directory.png").mkdir()
        RandomAccessFile(File(root, "large.jpg"), "rw").use { it.setLength(100L * 1024 * 1024 + 1) }
        assertTrue(files.changedPaths().isEmpty())
    }

    @Test fun truncatedBaselineDoesNotReportPreviouslyUnseenFiles() {
        val root = temp.newFolder("work").canonicalFile
        val crowded = File(root, "many").apply { mkdir() }
        repeat(1025) { File(crowded, "$it.md").writeText("old") }
        val files = CodexGeneratedFiles(root.path)
        val first = Files.newDirectoryStream(crowded.toPath()).use { it.iterator().next() }
        Files.delete(first)
        File(root, "new.html").writeText("new")
        assertEquals(listOf("new.html"), files.changedPaths())
    }
}
