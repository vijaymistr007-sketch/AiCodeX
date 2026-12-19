package com.aicode

import com.aicode.feature.agent.domain.tool.browser.workspaceHtml
import com.aicode.feature.agent.presentation.run.codexArtifacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 聊天区 Markdown 链接目标的「文件路径 vs 网址」判定与行号拆分（[asChatFilePath] / [splitPathAndLine]）。
 */
class ChatFileLinkTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun resolveHtml(link: String) = tmp.root.canonicalPath.let { root ->
        val (path, _) = splitPathAndLine(requireNotNull(asChatFilePath(link)))
        val local = workspaceHtml(chatWorkspacePath(path, root))
        codexArtifacts("", root, listOf(local)).singleOrNull()
    }

    @Test fun htmlLinksResolveToTheExactWorkspaceAttachment() {
        for (name in listOf("new_index.html", "atoll-jelly.html")) {
            val file = tmp.newFile(name).canonicalFile.apply { writeText("<p>test</p>") }
            for (link in listOf(name, "./$name:12", "~/workspace/$name", "/root/workspace/$name#top",
                "file:///root/workspace/$name?download#L3", "sandbox:/root/workspace/$name",
                "sandbox:~/workspace/$name", "sandbox:$name", file.path, "file://${file.path}")) {
                val attachment = requireNotNull(resolveHtml(link)) { link }
                assertEquals(link, file.path, attachment.localPath)
                assertEquals(link, "~/workspace/$name", attachment.containerPath)
                assertEquals(link, attachment, codexArtifacts("[page]($link)", tmp.root.canonicalPath).single())
            }
            assertNull(resolveHtml("missing/$name"))
        }
    }

    @Test fun decodeOnceAndKeepDirectoryAndPlus() {
        val file = tmp.newFolder("a b").resolve("x+y.html").apply { writeText("test") }
        assertEquals(file.canonicalPath, resolveHtml("sandbox:/root/workspace/a%20b/x+y.html")?.localPath)
        assertEquals(file.canonicalPath, resolveHtml("./a%20b/x%2By.html:7:3")?.localPath)
        assertEquals("a_b.kt" to 7, splitPathAndLine("a_b.kt:7:3"))
        assertEquals("a_b.kt" to 8, splitPathAndLine("a_b.kt#L8-L11"))
        assertEquals("a_b.kt" to 9, splitPathAndLine("a_b.kt:9#L8"))
    }

    @Test fun rejectsAmbiguousOrEscapingTargets() {
        for (link in listOf("file://host/root/workspace/page.html", "sandbox://host/page.html",
            "sandbox:/tmp/page.html", "//host/page.html", "../page.html", "file:///root/workspace/%2e%2e/page.html",
            "sandbox:/root/workspace/%252e%252e/page.html", "page%00.html", "page%zz.html")) {
            assertNull(link, asChatFilePath(link))
        }
        assertEquals("/host/project2/page.html", chatWorkspacePath("/host/project2/page.html", "/host/project"))
        assertEquals("/root/workspace/page.html", chatWorkspacePath("/root/workspace/page.html", null))
        assertEquals("/etc/hosts", chatWorkspacePath("/etc/hosts", "/host/project"))
    }


    // ---------- asChatFilePath：判定为文件路径 ----------

    @Test
    fun bare_file_name_with_line_is_file_path() {
        assertEquals("example.py:1", asChatFilePath("example.py:1"))
        assertEquals("config.json:1", asChatFilePath("config.json:1"))
        assertEquals("notes.md:12", asChatFilePath("notes.md:12"))
    }

    @Test
    fun relative_and_container_paths_are_file_paths() {
        assertEquals("notes.md", asChatFilePath("notes.md"))
        assertEquals("app/src/main/java/com/aicode/MainActivity.kt:42", asChatFilePath("app/src/main/java/com/aicode/MainActivity.kt:42"))
        assertEquals("~/workspace/example.py:1", asChatFilePath("~/workspace/example.py:1"))
        assertEquals("/etc/apk/repositories", asChatFilePath("/etc/apk/repositories"))
    }

    // ---------- asChatFilePath：判定为网址 ----------

    @Test
    fun web_urls_go_to_browser() {
        assertNull(asChatFilePath("https://github.com/a/b"))
        assertNull(asChatFilePath("http://example.com:8080/p"))
        assertNull(asChatFilePath("content://com.aicode.files/x"))
    }

    @Test
    fun opaque_url_schemes_go_to_browser() {
        assertNull(asChatFilePath("mailto:dev@example.com"))
        assertNull(asChatFilePath("tel:12345"))
        assertNull(asChatFilePath("MAILTO:dev@example.com"))
    }

    // ---------- splitPathAndLine ----------

    @Test
    fun trailing_line_number_is_split_off() {
        assertEquals("example.py" to 1, splitPathAndLine("example.py:1"))
        assertEquals("~/workspace/a.kt" to 42, splitPathAndLine("~/workspace/a.kt:42"))
    }

    @Test
    fun path_without_line_number_keeps_zero() {
        assertEquals("notes.md" to 0, splitPathAndLine("notes.md"))
        assertEquals("~/workspace/notes.md" to 0, splitPathAndLine("~/workspace/notes.md"))
    }

    @Test
    fun oversized_line_number_falls_back_to_zero() {
        assertEquals("a.kt" to 0, splitPathAndLine("a.kt:99999999999999"))
    }
}
