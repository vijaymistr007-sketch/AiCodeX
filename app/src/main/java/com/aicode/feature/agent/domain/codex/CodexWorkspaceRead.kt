package com.aicode.feature.agent.domain.codex

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.aicode.feature.agent.domain.permission.PermissionDecision
import com.aicode.feature.agent.domain.permission.PermissionRule
import java.io.File
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal val codexSensitiveName = Regex(
    "(?i)credential|secret|password|passwd|token|cookie|keystore|private[-_ ]?key|api[-_ ]?key|access[-_ ]?key|" +
        "id_(rsa|dsa|ecdsa|ed25519)|google-services|service[-_ ]?account|local\\.properties|gradle\\.properties|" +
        "(^|[._ -])(env|netrc|npmrc|pypirc|auth|secrets?|pem|key|p12|pfx|jks|kdbx|pub|ssh|gpg)([._ -]|$)"
)
internal val codexCredential = Regex(
    "(?i)-----BEGIN [A-Z0-9 ]{0,40}PRIVATE KEY|\\b(?:AKIA|ASIA)[A-Z0-9]{16}|gh[pousr]_|github_pat_|" +
        "sk-[a-z0-9_-]{16,}|AIza[\\w-]{30,}|xox[baprs]-|eyJ[\\w-]{6,}\\.eyJ|bearer\\s+\\S+|" +
        "://[^\\s/:@]+:[^\\s/@]+@|(?:password|passwd|pwd|secret|token|authorization|cookie|api[-_ ]?key|" +
        "access[-_ ]?key(?:[-_ ]?id)?|private[-_ ]?key)[\"']?\\s*[:=]"
)

internal object CodexWorkspaceRead {
    const val NAME = "workspace_read"
    private const val LIMIT = 32 * 1024
    private val privateDirectories = setOf(".git", ".aicode", ".codex", ".ssh")

    val spec = buildJsonObject {
        put("name", NAME)
        put("description", "Use this instead of pwd or ls for Android workspace inspection, including in subagents. The root is /root/workspace. Supply '.' for the root or a relative path for subdirectories and UTF-8 files. Listings include hidden names; [] means the directory is empty. Returns up to 256 entries or 32 KiB. No symlinks or private configuration.")
        put("inputSchema", buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("path")) })
            put("additionalProperties", false)
        })
    }

    fun validPath(path: String): Boolean = path == "." || (path.length in 1..4096 &&
        path.none { it.isISOControl() || it == '\\' } && path.split('/').all {
            it.isNotBlank() && it != "." && it != ".." && it.lowercase() !in privateDirectories &&
                !codexSensitiveName.containsMatchIn(it)
        })

    fun allowed(rules: List<PermissionRule>) = rules.none {
        it.decision == PermissionDecision.DENY && it.toolName.lowercase() in setOf(NAME, "readfile", "list")
    }

    fun target(root: File, path: String): File {
        require(root.isAbsolute && root.parentFile != null && validPath(path))
        val file = if (path == ".") root else File(root, path)
        require(file.canonicalFile == file)
        return file
    }

    fun read(root: File, path: String): String {
        val file = target(root, path)
        val fd = Os.open(file.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK, 0)
        val descriptor = try { ParcelFileDescriptor.dup(fd) } finally { Os.close(fd) }
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
            // 规范化之后路径组件仍可能被替换，只读取已经核验的描述符。
            val pinned = "/proc/self/fd/${descriptor.fd}"
            require(Os.readlink(pinned) == file.path)
            val stat = Os.fstat(descriptor.fileDescriptor)
            if (OsConstants.S_ISDIR(stat.st_mode)) {
                val names = java.nio.file.Files.newDirectoryStream(File(pinned).toPath()).use { entries ->
                    entries.asSequence().take(257).map { it.fileName.toString() }.toList()
                }
                val listing = names.take(256).sorted().joinToString("\n") { JsonPrimitive(it).toString() }.ifEmpty { "[]" }
                listing.take(LIMIT) + if (names.size > 256 || listing.length > LIMIT) "\n[truncated]" else ""
            } else {
                require(OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink.toLong() == 1L)
                val bytes = ByteArray(LIMIT + 1)
                var n = 0
                while (n < bytes.size) {
                    val count = input.read(bytes, n, bytes.size - n)
                    if (count <= 0) break
                    n += count
                }
                val text = String(bytes, 0, minOf(n, LIMIT), Charsets.UTF_8)
                require('\u0000' !in text && !codexCredential.containsMatchIn(text))
                if (n > LIMIT) "$text\n[truncated]" else text
            }
        }
    }
}
