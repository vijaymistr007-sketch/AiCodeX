package com.aicode.feature.agent.domain.container

import android.content.res.AssetManager
import android.os.Build
import android.system.Os
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object BuiltinCodex {
    private val mutex = Mutex()

    suspend fun prepare(assets: AssetManager, installer: ContainerInstaller, force: Boolean): String =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val abi = Build.SUPPORTED_64_BIT_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
                    ?: error("Unsupported Codex ABI")
                val asset = "codex/$abi/codex"
                val expected = assets.open("$asset.sha256").bufferedReader().use { it.readText().trim() }
                check(expected.matches(Regex("[a-fA-F0-9]{64}"))) { "Invalid Codex SHA-256" }
                val root = installer.aicodeDir
                val dir = File(root, "builtin-codex")
                check(!Files.isSymbolicLink(root.toPath()) && !Files.isSymbolicLink(dir.toPath()))
                check(dir.mkdirs() || dir.isDirectory)
                val target = File(dir, "codex")
                if (force || Files.isSymbolicLink(target.toPath()) || !target.isFile ||
                    !target.canExecute() || !target.canRead() || !matches(target, expected)
                ) {
                    val tmp = File.createTempFile("codex-", ".tmp", dir)
                    try {
                        assets.open(asset, AssetManager.ACCESS_STREAMING).use { input ->
                            tmp.outputStream().use { output ->
                                input.copyTo(output, 128 * 1024)
                                output.fd.sync()
                            }
                        }
                        check(tmp.length() > 0 && matches(tmp, expected)) { "Codex SHA-256 mismatch" }
                        Os.chmod(tmp.path, 0x1C0) // 0700
                        check(tmp.canExecute()) { "Codex is not executable" }
                        Os.rename(tmp.path, target.path)
                    } finally {
                        tmp.delete()
                    }
                }
                installer.containerPathFor(target)
            }
        }

    private fun matches(file: File, expected: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.equals(expected, ignoreCase = true)
    }
}
