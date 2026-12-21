package com.aicode.feature.agent.domain.shizuku

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootWorkspaceCommandPolicyTest {
    @Test fun onlyKnownReadOnlyCommandsAndResolvedWorkspacePathsAreAllowed() {
        val workspace = Files.createTempDirectory("root-workspace").toFile()
        val outside = Files.createTempDirectory("root-outside").toFile()
        workspace.resolve("notes.txt").writeText("readable")
        outside.resolve("private.txt").writeText("private")
        Files.createSymbolicLink(workspace.toPath().resolve("shortcut"), outside.toPath())

        for (command in listOf(
            "ls -la", "ls notes.txt", "cat notes.txt", "head -n 10 notes.txt", "tail -c 200 notes.txt",
            "wc -l notes.txt", "grep -n -e readable notes.txt", "rg -i notes notes.txt", "diff notes.txt notes.txt"
        )) assertTrue(command, RootWorkspaceCommandPolicy.allows(command, workspace.path))
        assertEquals(
            "cd '${workspace.canonicalPath}' && PATH=/system/bin:/system/xbin:/vendor/bin cat notes.txt",
            RootWorkspaceCommandPolicy.workingDirectoryCommand("cat notes.txt", workspace.path)
        )
        for (command in listOf(
            "cat ../outside/private.txt", "cat shortcut/private.txt", "cat /etc/passwd", "ls /storage/emulated/0",
            "ls -R .", "ls -L .", "grep -Ri secret .", "ls *.txt", "ls ${'$'}PATH", "ls {.,/etc}",
            "grep -f/etc/passwd .", "grep --file=/etc/passwd .", "grep -f /etc/passwd .", "grep -R secret .",
            "grep * .", "grep -e * .", "diff file {one,/etc/passwd}",
            "rm notes.txt", "touch notes.txt", "chmod 777 notes.txt", "find . -type f", "node script.js",
            "sh -c 'cat notes.txt'", "./cat notes.txt", "/system/bin/cat notes.txt", "${'$'}HOME/cat notes.txt",
            "ls notes.txt; cat /etc/passwd", "ls notes.txt | cat", "PATH=/tmp ls ."
        )) assertFalse(command, RootWorkspaceCommandPolicy.allows(command, workspace.path))
    }

    @Test fun missingWorkspaceFailsClosed() {
        assertFalse(RootWorkspaceCommandPolicy.allows("ls", ""))
        assertFalse(RootWorkspaceCommandPolicy.allows("ls", "/path/that/does/not/exist"))
    }
}