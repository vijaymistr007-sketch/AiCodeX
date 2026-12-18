package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.presentation.component.RewindOption.*
import com.aicode.feature.workspace.domain.sha256Fingerprint
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.*
import org.junit.Test

class CodexRewindTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun mapsContainerPathsAndRejectsDirectoriesAndEscapes() {
        val root = folder.root.path
        val file = folder.newFile("a").canonicalFile
        folder.newFolder("dir")
        assertEquals(file, rewindTarget(root, "/root/workspace/a"))
        assertEquals(file, rewindTarget(root, "./a"))
        for (bad in listOf("dir", "dir/../a", "/root/workspace2/a", "../a")) {
            assertThrows(IllegalArgumentException::class.java) { rewindTarget(root, bad) }
        }
    }

    @Test fun verifiesDigestAfterStaging() {
        val file = folder.newFile("a").apply { writeText("new") }
        val expected = sha256Fingerprint(file.readBytes())
        val original = "old".encodeToByteArray()
        assertFalse(restoreOriginal(file, original, expected) { file.writeText("mine") })
        assertEquals("mine", file.readText())
        file.writeText("new")
        assertTrue(restoreOriginal(file, original, expected) {})
        assertEquals("old", file.readText())
        assertEquals(1, folder.root.list()?.size)
    }

    @Test fun failedRestoreNeverTruncates() = runBlocking {
        for (mode in listOf(RESTORE_CODE, RESTORE_CODE_AND_CONVERSATION)) {
            assertFalse(runRewind(mode, { false }) { error("unexpected truncate") })
        }
    }

    @Test fun combinedRequiresSuccessfulRestoreFirst() = runBlocking {
        val calls = mutableListOf<String>()
        assertTrue(runRewind(RESTORE_CODE_AND_CONVERSATION, { calls.add("restore") }) { calls.add("truncate") })
        assertEquals(listOf("restore", "truncate"), calls)
    }

    @Test fun independentModes() = runBlocking {
        assertTrue(runRewind(RESTORE_CONVERSATION, { error("unexpected write") }) {})
        assertTrue(runRewind(RESTORE_CODE, { true }) { error("unexpected truncate") })
    }

    @Test fun patchMustMatchOriginalExactly() {
        val diff = "@@ -2 +2 @@\n-old\n+new\n"
        assertEquals("first\nnew\n", expectedUpdate("first\nold\n", diff))
        assertNull(expectedUpdate("first\nmine\n", diff))
        assertNull(expectedUpdate("first\nold\n", diff + diff))
        assertNull(expectedUpdate("first\nold\n", diff.replace("+2", "+2,3")))
        assertFalse(CodexRewind("m", "/project").ready())
    }
}
