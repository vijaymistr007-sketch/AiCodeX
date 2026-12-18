package com.aicode.feature.agent.presentation.run

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.ArrayDeque

internal class CodexGeneratedFiles(private val cwd: String) {
    private data class Stamp(val size: Long, val modified: FileTime, val key: Any?)

    private class Snapshot {
        val files = mutableMapOf<Path, Stamp>()
        val seen = mutableSetOf<Path>()
        val complete = mutableSetOf<Path>()

        fun wasAbsent(path: Path): Boolean {
            // Only a fully enumerated parent can establish that a child was missing.
            var child = path
            while (child !in seen) {
                val parent = child.parent ?: return false
                if (parent in complete) return true
                child = parent
            }
            return false
        }
    }

    private val before = snapshot()

    fun changedPaths(): List<String> {
        val root = File(cwd).toPath()
        return snapshot().files.filter { (path, stamp) ->
            stamp.size in 1L..100L * 1024 * 1024 &&
                (before.files[path]?.let { it != stamp } ?: before.wasAbsent(path))
        }.keys.map { root.relativize(it).toString() }
            .sortedWith(compareBy({ priority(it) }, { it }))
    }

    private fun snapshot(): Snapshot {
        val result = Snapshot()
        val root = File(cwd).toPath()
        if (!root.isAbsolute || root.parent == null || root.normalize() != root) return result
        var ancestor = root.root
        for (part in root) {
            ancestor = ancestor.resolve(part)
            if (!Files.isDirectory(ancestor, NOFOLLOW_LINKS)) return result
        }
        result.seen.add(root)
        val pending = ArrayDeque<Path>()
        pending.add(root)
        var remaining = 4096
        var directories = 96
        while (pending.isNotEmpty() && directories-- > 0 && remaining > 0) {
            val dir = pending.removeFirst()
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) continue
            runCatching {
                Files.newDirectoryStream(dir).use { stream ->
                    var count = 0
                    for (path in stream) {
                        if (count++ >= 1024 || remaining == 0) return@use
                        remaining--
                        val name = path.fileName.toString()
                        if (name.startsWith('.') || name.isBlank() || name != name.trim() ||
                            name.any { it.isISOControl() || it in "\\:?%~" }) continue
                        val lower = name.lowercase()
                        if (lower in ignored || sensitive.containsMatchIn(name)) continue
                        result.seen.add(path)
                        val attrs = runCatching {
                            Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                        }.getOrNull() ?: continue
                        if (attrs.isDirectory && path.nameCount - root.nameCount <= 5) {
                            if (lower in outputs) pending.addFirst(path) else pending.addLast(path)
                        } else if (attrs.isRegularFile && priority(lower) < 3 && root.relativize(path).toString().length <= 2048) {
                            result.files[path] = Stamp(attrs.size(), attrs.lastModifiedTime(), attrs.fileKey())
                        }
                    }
                    result.complete.add(dir)
                }
            }
        }
        return result
    }

    private companion object {
        val outputs = setOf("out", "output", "outputs", "artifacts", "export", "exports", "reports", "docs", "images", "generated", "结果", "输出")
        val ignored = setOf(
            "src", "source", "sources", "build", "dist", "target", "bin", "obj", "gradle", "cache", "caches",
            "node_modules", "vendor", "deps", "dependencies", "venv", "__pycache__", "site-packages", "coverage"
        )
        val sensitive = Regex("secret|credential|password|passwd|token|private|api[-_]?key|keystore|cookie|auth|密钥|密码|凭据|私钥|(?:^|[._-])(?:env|keys?|ssh|pem|p12|pfx|jks|id_rsa|id_ed25519|id_ecdsa|id_dsa|google-services|service[-_]?account|kubeconfig|netrc)(?:[._-]|$)", RegexOption.IGNORE_CASE)

        fun priority(name: String): Int = when (name.substringAfterLast('.', "").lowercase()) {
            "html", "htm" -> 0
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "md", "csv", "txt", "tsv", "markdown", "odt", "ods", "odp" -> 1
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "avif", "heic", "heif" -> 2
            else -> 3
        }
    }
}
