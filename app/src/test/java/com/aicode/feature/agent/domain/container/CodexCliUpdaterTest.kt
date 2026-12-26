package com.aicode.feature.agent.domain.container

import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CodexCliUpdaterTest {
    @get:Rule val folder = TemporaryFolder()
    private val name = "codex-aarch64-unknown-linux-musl"
    private val json = """{
        "draft":false,"prerelease":false,"tag_name":"rust-v0.140.10","body":"notes",
        "assets":[{"name":"$name.tar.gz","size":200,"digest":"sha256:${"a".repeat(64)}",
        "browser_download_url":"https://github.com/openai/codex/releases/download/rust-v0.140.10/$name.tar.gz"}]
    }"""

    private fun digest(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)
        .joinToString("") { "%02x".format(it) }

    @Test fun stableReleaseUsesNumericOrder() {
        val pkg = CodexPackage.parse(json, "arm64-v8a")
        assertEquals(CodexCliRelease("0.140.10", "notes", true), pkg.release("0.140.9"))
        assertFalse(pkg.release("0.140.10").available)
        assertFalse(pkg.release("1.0.0").available)
        assertEquals("codex-x86_64-unknown-linux-musl", CodexPackage.parse(json.replace("aarch64", "x86_64"), "x86_64").member)
    }

    @Test fun hostMustMatchReleaseAndArchitecture() {
        val host = "codex-code-mode-host-aarch64-unknown-linux-musl"
        assertEquals(host, CodexPackage.parse(json.replace(name, host), "arm64-v8a", host = true).member)
        assertThrows(NoSuchElementException::class.java) { CodexPackage.parse(json, "arm64-v8a", host = true) }
    }

    @Test fun rejectsUntrustedMetadata() {
        for (bad in listOf(json.replace("false", "true"), json.replace("0.140.10", "0.140.10-alpha"),
            json.replace("github.com", "github.com.invalid"), json.replace("sha256:", "md5:"))) {
            assertThrows(IllegalArgumentException::class.java) { CodexPackage.parse(bad, "arm64-v8a") }
        }
    }

    @Test fun checksArchiveBeforeExtractionAndRejectsTraversal() {
        val out = folder.newFile()
        val elf = byteArrayOf(127, 69, 76, 70, 2, 1).copyOf(64).apply { this[18] = 183.toByte() }
        for (path in listOf("../$name", name)) {
            val archive = folder.newFile()
            TarArchiveOutputStream(GZIPOutputStream(archive.outputStream())).use { tar ->
                tar.putArchiveEntry(TarArchiveEntry(path).apply { size = elf.size.toLong() })
                tar.write(elf)
                tar.closeArchiveEntry()
            }
            val pkg = CodexPackage.parse(json, "arm64-v8a").copy(size = archive.length())
            assertThrows(IllegalStateException::class.java) { pkg.unpack(archive, out) }
            assertEquals(0L, out.length())
            val verified = pkg.copy(digest = digest(archive.readBytes()))
            if (path == name) {
                verified.unpack(archive, out)
                assertArrayEquals(elf, out.readBytes())
            } else assertThrows(IllegalArgumentException::class.java) { verified.unpack(archive, out) }
        }
    }

    @Test fun newBundleReplacesOldCacheAndPreservesOlderManualDownload() {
        val root = folder.newFolder()
        val store = CodexStore(root, "arm64-v8a")
        val manual = root.resolve("builtin-codex/codex-0.178.0").apply {
            writeText("manual")
            check(setExecutable(true))
        }
        root.parentFile.resolve("codex-arm64-v8a.active").writeText("0.178.0:${digest(manual.readBytes())}")
        assertNull(store.updated())
        assertEquals("0.179.0", store.currentVersion())
        val cached = store.bundled(false, digest("old".toByteArray())) { "old".byteInputStream() }
        val hash = digest("new".toByteArray())
        store.bundled(false, hash) { "new".byteInputStream() }
        assertEquals("new", cached.readText())
        assertEquals("manual", manual.readText())
        assertEquals(cached, store.bundled(false, hash) { error("Already installed") })
    }

    @Test fun upgradeKeepsOldFileAndCorruptionAllowsOfflineRepair() {
        val store = CodexStore(folder.newFolder(), "arm64-v8a")
        fun install(version: String) {
            val tmp = store.temp().apply { writeText(version) }
            val helper = store.temp().apply { writeText("host-$version") }
            store.activate(version, tmp, digest(tmp.readBytes()), helper, digest(helper.readBytes()))
        }
        install("0.179.1")
        val old = requireNotNull(store.updated()).second
        install("0.180.0")
        assertEquals("0.179.1", old.readText())
        assertEquals("host-0.179.1", old.resolveSibling("codex-code-mode-host").readText())
        assertThrows(IllegalArgumentException::class.java) { install("0.179.1") }
        assertEquals("0.180.0", store.currentVersion())
        requireNotNull(store.updated()).second.resolveSibling("codex-code-mode-host").writeText("corrupt")
        assertNull(store.updated())
        install("0.180.0")
        requireNotNull(store.updated()).second.writeText("corrupt")
        assertNull(store.updated())
        val hash = digest("offline".toByteArray())
        val bundled = store.bundled(false, hash) { "offline".byteInputStream() }
        assertThrows(IllegalStateException::class.java) { store.bundled(true, hash) { "bad".byteInputStream() } }
        assertEquals("offline", bundled.readText())
    }
}
