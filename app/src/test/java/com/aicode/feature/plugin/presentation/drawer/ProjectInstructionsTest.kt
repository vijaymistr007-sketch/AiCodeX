package com.aicode.feature.plugin.presentation.drawer

import com.aicode.feature.agent.domain.container.ExecutionBackendRegistry
import com.aicode.feature.workspace.domain.FileAccessProvider
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectInstructionsTest {
    private val local = ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID
    private val project = "/data/user/0/com.aicode/files/projects/default"
    private var mapped = project
    private var link: String? = null
    private var content: String? = null
    private var reads = 0
    private var writes = 0
    private val files = Proxy.newProxyInstance(
        FileAccessProvider::class.java.classLoader, arrayOf(FileAccessProvider::class.java)
    ) { _, method, args ->
        val directory = method.name == "isDirectory"
        assertEquals(if (directory) "~/workspace" else "~/workspace/AGENTS.md", args[0])
        when (method.name) {
            "isDirectory" -> true
            "resolvePath" -> if (args[1] == true && link != null) link else "$mapped/AGENTS.md"
            "exists", "isFile" -> content != null
            "readBytes" -> { reads++; checkNotNull(content).encodeToByteArray() }
            "writeFile" -> {
                assertEquals(content != null, args[2])
                writes++
                content = args[1] as String
                null
            }
            else -> error(method.name)
        }
    } as FileAccessProvider

    @Test fun defaultProjectCreatesReadsAndUpdatesThroughVirtualRoot() {
        val missing = files.transferInstructions(project, local)
        files.transferInstructions(project, local, missing, "中文\r\n")
        val loaded = files.transferInstructions(project, local)
        assertEquals("中文\r\n", loaded.content)
        files.transferInstructions(project, local, loaded, "")
        assertEquals("", content)
        assertEquals(2, writes)
    }

    @Test fun changedMappingBlocksReadAndSaveEvenWhenContentMatches() {
        content = "same"
        val original = files.transferInstructions(project, local)
        mapped = "$project-copy"
        assertThrows(IllegalStateException::class.java) { files.transferInstructions(project, local) }
        assertThrows(IllegalStateException::class.java) {
            files.transferInstructions(project, local, original, "new")
        }
        assertEquals(1, reads)
        assertEquals(0, writes)
    }

    @Test fun remotePathPreservesWhitespaceAndUnicode() {
        mapped = "/home/user/ 项目 #1 "
        val result = files.transferInstructions("$mapped/", ExecutionBackendRegistry.BUILTIN_REMOTE_SSH_ID)
        assertEquals("$mapped/AGENTS.md", result.target)
    }

    @Test fun linkAndExternalChangesBlockSave() {
        val original = files.transferInstructions(project, local)
        content = "external"
        link = "/other/AGENTS.md"
        assertThrows(IllegalStateException::class.java) { files.transferInstructions(project, local, original, "draft") }
        assertEquals(0, reads)
        link = null
        assertThrows(IllegalStateException::class.java) { files.transferInstructions(project, local, original, "draft") }
        assertEquals(0, writes)
    }
}
