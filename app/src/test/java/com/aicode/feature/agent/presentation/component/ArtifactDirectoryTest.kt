package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.presentation.AgentAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtifactDirectoryTest {
    private fun attachment(path: String) = AgentAttachment(
        path.substringAfterLast('/'), "~/workspace/$path", "/project/$path", "text/plain", 1L, false
    )

    @Test fun expandsRootThroughParentOnly() {
        assertEquals(listOf("~/workspace"), artifactDirectories("/project", attachment("file.txt")))
        assertEquals(
            listOf("~/workspace", "~/workspace/文档", "~/workspace/文档/a b"),
            artifactDirectories("/project", attachment("文档/a b/file.txt"))
        )
    }

    @Test fun rejectsAmbiguousPathsAndOtherWorkspaces() {
        for (path in listOf("../x", "a/../x", "a/./x", "a//x", "a\\x", "a/%2e%2e/x", "x#y", "a/")) {
            assertTrue(path, artifactDirectories("/project", attachment(path)).isEmpty())
        }
        val item = attachment("dir/x")
        assertTrue(artifactDirectories("/project2", item).isEmpty())
        assertTrue(artifactDirectories("/project", item.copy(containerPath = "~/workspace2/dir/x")).isEmpty())
    }

    @Test fun directoryRequestsFollowPathAcrossTreeUpdates() {
        assertNull(FileDrawerRequest().directory)
        val target = com.aicode.feature.agent.presentation.FileTreeNode(
            entry = com.aicode.feature.workspace.domain.FileEntry(name = "dir", isDirectory = true, size = 0, lastModified = 0),
            path = "~/workspace/dir", depth = 1, isExpanded = true
        )
        val request = FileDrawerRequest(target.path)
        assertEquals(0, request.indexIn(listOf(target)))
        assertEquals(1, request.indexIn(listOf(target.copy(path = "~/workspace/a"), target)))
        assertEquals(-1, request.indexIn(listOf(target.copy(isExpanded = false))))
        assertEquals(-1, request.indexIn(listOf(target.copy(hasError = true))))
        assertEquals(-1, request.indexIn(emptyList()))
    }
}
