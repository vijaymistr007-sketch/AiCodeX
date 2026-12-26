package com.aicode.feature.agent.domain.tool.browser

import com.aicode.feature.agent.domain.container.ContainerInstaller
import com.aicode.feature.settings.data.repository.ContainerSettingsRepository
import com.aicode.feature.workspace.data.repository.WorkspaceRepository
import com.aicode.feature.workspace.domain.LocalFileAccess
import com.aicode.feature.workspace.domain.PathHomeResolver
import com.aicode.feature.workspace.domain.WorkspacePathMapper
import com.aicode.feature.workspace.domain.model.WorkspaceRef
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.yield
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
    @Test fun chatPreviewIsClearedOnHandoffAndWorkspaceChange() {
        val state = BrowserWorkspaceState()
        val target = BrowserForeground("one", requireNotNull(state.token.value), "tab")
        val preview = BrowserChatPreview(target, "https://example.org", "navigate")
        state.showChatPreview(preview)
        state.clearChatPreview("other")
        assertEquals(preview, state.chatPreview.value)
        val handoff = state.beginHandoff(target)
        assertNull(state.chatPreview.value)
        state.showChatPreview(preview)
        assertNull(state.chatPreview.value)
        state.completeHandoff(handoff.id, true)
        state.showChatPreview(preview)
        state.clearChatPreview("one")
        assertNull(state.chatPreview.value)
        state.showChatPreview(preview)
        state.invalidate()
        state.showChatPreview(preview)
        assertNull(state.chatPreview.value)
    }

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

    @Test fun localDirectoryAndSelectedDocumentAreResolvedSeparately() {
        val workspace = mockk<WorkspaceRepository>()
        val installer = mockk<ContainerInstaller>()
        val settings = mockk<ContainerSettingsRepository>()
        val home = mockk<PathHomeResolver>()
        every { workspace.currentPath() } returns temp.root.absolutePath
        every { installer.aicodeDir } returns temp.root.resolve("global")
        every { installer.rootfsDirFor(any()) } returns temp.root.resolve("rootfs")
        every { settings.activeProfileFlow } returns emptyFlow()
        every { home.home() } returns "/root"
        every { home.expandHome(any()) } answers { firstArg<String>().replaceFirst("~/", "/root/") }
        val access = LocalFileAccess(WorkspacePathMapper(workspace, installer, settings, home))
        val root = access.copyToLocal("~/workspace")
        assertEquals(temp.root.canonicalFile, root.canonicalFile)
        temp.newFile("a b.html").writeText("<title>first</title>")
        temp.newFile("second.html").writeText("<title>second</title>")
        temp.newFile("style.css")
        val first = checkedWorkspaceFile(root, access.copyToLocal("~/workspace/a b.html"))
        val second = checkedWorkspaceFile(root, access.copyToLocal("~/workspace/second.html"))
        assertTrue(runCatching { checkedWorkspaceFile(first, first) }.isFailure)
        assertEquals("<title>first</title>", previewResource(first, first.name, true).readText())
        assertEquals("<title>second</title>", previewResource(second, second.name, true).readText())
        assertTrue(previewResource(first, "style.css", false).isFile)
        assertTrue(runCatching { previewResource(first, second.name, true) }.isFailure)
        assertTrue(runCatching { previewResource(first, first.name, false) }.isFailure)
        assertTrue(runCatching { previewResource(first, "style.css", true) }.isFailure)
        Files.createSymbolicLink(root.resolve("alias.css").toPath(), root.resolve("style.css").toPath())
        assertTrue(runCatching { previewResource(first, "alias.css", false) }.isFailure)
    }

    @Test fun manualNavigationRequiresCurrentSessionWorkspaceAndTab() = runBlocking {
        val state = BrowserWorkspaceState()
        val ref = WorkspaceRef("local", "one")
        state.invalidate()
        state.drainAndClear()
        state.activate(ref)
        val token = requireNotNull(state.token.value)
        val target = BrowserForeground("s", token, "tab")
        assertTrue(state.matchesTarget(target, "s", ref, "tab"))
        assertFalse(state.matchesTarget(target, "other", ref, "tab"))
        assertFalse(state.matchesTarget(target, "s", null, "tab"))
        assertFalse(state.matchesTarget(target, "s", WorkspaceRef("local", "two"), "tab"))
        assertFalse(state.matchesTarget(target, "s", ref, "other"))
        state.invalidate()
        state.drainAndClear()
        state.activate(ref)
        assertFalse(state.matchesTarget(target, "s", ref, "tab"))
    }

    @Test fun manualAndModelPreviewWaitWithoutOverlappingOrReplaying() = runBlocking {
        val state = BrowserWorkspaceState()
        val token = requireNotNull(state.token.value)
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        var opens = 0
        val first = async {
            state.withManualPreview(token) {
                assertTrue(state.modelCalls.isLocked)
                firstEntered.complete(Unit)
                releaseFirst.await()
                opens++
            }
        }
        firstEntered.await()
        val second = async { state.withManualPreview(token) { opens++ } }
        yield()
        assertEquals(0, opens)
        releaseFirst.complete(Unit)
        first.await()
        second.await()
        assertFalse(state.modelCalls.isLocked)
        val pending = state.beginHandoff(BrowserForeground("s", token, "tab"))
        state.withManualPreview(token) { opens++ }
        state.completeHandoff(pending.id, false)
        assertFalse(pending.completed.await())
        assertEquals(2, opens)
        assertTrue(runCatching { state.withManualPreview(token) { error("load failed") } }.isFailure)
        assertFalse(state.modelCalls.isLocked)
    }

    @Test fun handoffRejectsStaleCompletionAndCancelsOnInvalidation() = runBlocking {
        val state = BrowserWorkspaceState()
        val ref = WorkspaceRef("local", "one")
        state.invalidate()
        state.drainAndClear()
        state.activate(ref)
        val token = requireNotNull(state.token.value)
        val event = BrowserForeground("s", token, "tab-1")
        val pending = state.beginHandoff(event)
        assertTrue(state.handoff.value === pending)
        assertFalse(pending.completed.isCompleted)
        state.completeHandoff("stale", true)
        assertFalse(pending.completed.isCompleted)
        state.completeHandoff(pending.id, true)
        assertTrue(pending.completed.await())
        assertNull(state.handoff.value)
        val cancelled = state.beginHandoff(event)
        state.completeHandoff(pending.id, true)
        assertFalse(cancelled.completed.isCompleted)
        state.invalidate()
        assertTrue(cancelled.completed.isCancelled)
        assertNull(state.handoff.value)
        assertTrue(runCatching { state.beginHandoff(event) }.isFailure)
    }
}
