package com.aicode.feature.agent.domain.tool.browser

import com.aicode.feature.workspace.domain.model.WorkspaceRef
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BrowserPreviewTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun normalizesOnlyWorkspaceHtml() {
        listOf("~/workspace/a b.html", "/root/workspace/a b.html", "file:///root/workspace/a%20b.html").forEach {
            assertEquals("~/workspace/a b.html", workspaceHtml(it))
        }
        listOf("/etc/test.html", "~/workspace2/a.html", "~/workspace/../a.html", "~/workspace/a.js",
            "file://host/root/workspace/a.html", "file:///root/workspace/%2e%2e/a.html",
            "file:///root/workspace/a.html?x", "~/workspace/a\\b.html", "~/workspace/%2e%2e/b.html").forEach {
            assertTrue(it, runCatching { workspaceHtml(it) }.isFailure)
        }
    }

    @Test fun rejectsSiblingAndDirectorySymlinkEscape() {
        val root = temp.newFolder("work")
        val other = temp.newFolder("work2")
        val html = other.resolve("index.html").apply { writeText("hello") }
        Files.createSymbolicLink(root.resolve("outside").toPath(), other.toPath())
        assertTrue(runCatching { checkedWorkspaceFile(root, html) }.isFailure)
        assertTrue(runCatching { checkedWorkspaceFile(root, root.resolve("outside/index.html")) }.isFailure)
        val inside = root.resolve("index.html").apply { writeText("hello") }
        assertEquals(inside.canonicalFile, checkedWorkspaceFile(root, inside))
    }

    @Test fun foregroundAndHandoffAreSingleUseAndScoped() = runBlocking {
        val state = BrowserWorkspaceState()
        val ref = WorkspaceRef("local", "one")
        state.invalidate()
        state.drainAndClear()
        state.activate(ref)
        val token = requireNotNull(state.token.value)
        val event = BrowserForeground("s", token, "tab-1")
        val pending = state.beginHandoff(event)
        assertTrue(state.consumeForeground(event, "s", ref, "tab-1"))
        assertFalse(state.consumeForeground(event, "s", ref, "tab-1"))
        assertFalse(pending.completed.isCompleted)
        state.completeHandoff("stale", true)
        assertFalse(pending.completed.isCompleted)
        state.completeHandoff(pending.id, true)
        assertTrue(pending.completed.await())
        val mismatch = state.beginHandoff(event)
        assertFalse(state.consumeForeground(event, "other", ref, "tab-1"))
        assertFalse(mismatch.completed.await())
        state.requestForeground(event)
        assertFalse(state.consumeForeground(event, "s", ref, "tab-2"))
        state.offerHtmlPreview("s", token, "~/workspace/index.html")
        val preview = requireNotNull(state.preview.value)
        assertTrue(state.consumePreview(preview))
        assertFalse(state.consumePreview(preview))
        val cancelled = state.beginHandoff(event)
        state.invalidate()
        assertTrue(cancelled.completed.isCancelled)
        assertNull(state.handoff.value)
        assertNull(state.foregroundRequests.value)
        state.offerHtmlPreview("s", token, "~/workspace/index.html")
        assertNull(state.preview.value)
    }
}
