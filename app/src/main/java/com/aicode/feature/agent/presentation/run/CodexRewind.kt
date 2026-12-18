package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.presentation.component.RewindOption
import com.aicode.feature.workspace.domain.FileAccessProvider
import com.aicode.feature.workspace.domain.LocalFileAccess
import com.aicode.feature.workspace.domain.sha256Fingerprint
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal suspend fun runRewind(
    option: RewindOption,
    restore: suspend () -> Boolean,
    truncate: suspend () -> Unit
): Boolean {
    if (option != RewindOption.RESTORE_CONVERSATION && !restore()) return false
    if (option != RewindOption.RESTORE_CODE) truncate()
    return true
}

// 只接受能从原文精确推导写后全文的补丁，不能把事件到达时的磁盘版本当成 AI 写入版本。
internal fun expectedUpdate(before: String, diff: String): String? {
    if (!before.endsWith('\n') || '\r' in before || '\u0000' in before) return null
    val lines = before.dropLast(1).split('\n')
    val patch = diff.removeSuffix("\n").split('\n')
    val start = if (patch.first().startsWith("--- ") && patch.getOrNull(1)?.startsWith("+++ ") == true) 2 else 0
    val header = Regex("@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*")
        .matchEntire(patch.getOrNull(start) ?: return null)?.groupValues ?: return null
    val index = (header[1].toIntOrNull() ?: return null) - 1
    if (index !in lines.indices || header[1] != header[3]) return null
    val old = mutableListOf<String>()
    val new = mutableListOf<String>()
    for (line in patch.drop(start + 1)) {
        when (line.firstOrNull()) {
            ' ' -> { old.add(line.drop(1)); new.add(line.drop(1)) }
            '-' -> old.add(line.drop(1))
            '+' -> new.add(line.drop(1))
            else -> return null
        }
    }
    if (old.isEmpty() || new.isEmpty() || old == new || old.size > lines.size - index ||
        old.size != header[2].ifEmpty { "1" }.toIntOrNull() || new.size != header[4].ifEmpty { "1" }.toIntOrNull() ||
        lines.subList(index, index + old.size) != old) return null
    return (lines.take(index) + new + lines.drop(index + old.size)).joinToString("\n", postfix = "\n")
}

private const val CODEX_ROOT = "/root/workspace"

internal fun rewindTarget(root: String, name: String): File {
    val relative = name.removePrefix("$CODEX_ROOT/").removePrefix("./")
    require(relative.trim() == relative && relative.split('/').none { it.isEmpty() || it == ".." || it == "." })
    val base = File(root).canonicalFile
    require(base.parentFile != null && base.isDirectory)
    val file = File(base, relative)
    require(file.canonicalFile == file && file.isFile)
    return file
}

internal fun restoreOriginal(target: File, bytes: ByteArray, expected: String, validate: () -> Unit): Boolean {
    val temp = File.createTempFile(".rewind-", ".tmp", requireNotNull(target.parentFile))
    try {
        temp.outputStream().use { it.write(bytes); it.fd.sync() }
        if (!temp.readBytes().contentEquals(bytes)) return false
        validate()
        if (sha256Fingerprint(target.readBytes()) != expected) return false
        Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE)
        return target.readBytes().contentEquals(bytes)
    } finally {
        temp.delete()
    }
}

internal class FileRewinds(private val messageId: String, private val root: String) {
    private val files = linkedMapOf<String, Pair<String, CodexRewind>>()
    private val repeated = mutableSetOf<String>()

    fun observe(item: JsonObject, completing: Boolean, access: FileAccessProvider) {
        if ((item["type"] as? JsonPrimitive)?.content != "fileChange") return
        val id = (item["id"] as? JsonPrimitive)?.content ?: return
        for (change in item["changes"] as? JsonArray ?: return) {
            val path = ((change as? JsonObject)?.get("path") as? JsonPrimitive)?.content ?: continue
            val key = path.removePrefix("$CODEX_ROOT/").removePrefix("./")
            if (key in repeated) continue
            if (!completing) {
                if (files.remove(key) != null) {
                    repeated.add(key)
                    continue
                }
                if (files.size >= 16) continue
                files[key] = "tool_$id" to CodexRewind(messageId, root)
            }
            val snapshot = files[key]?.second ?: continue
            snapshot.observe(JsonObject(item + ("changes" to JsonArray(listOf(change)))), completing, access)
        }
    }

    fun available() = files.filterValues { it.second.ready() }
}

internal class CodexRewind(val messageId: String, private val root: String) {
    private var started: JsonObject? = null
    private var invalid = false
    private var original: ByteArray? = null
    private var path = ""
    private var resolved: String? = null
    private var expected: String? = null

    private fun local(files: FileAccessProvider): LocalFileAccess {
        val access = files.backendFor(path) as LocalFileAccess
        // root 是宿主目录，只有 Codex 返回的路径需要经过容器映射。
        val current = rewindTarget(root, path).path
        check(File(access.resolvePath(CODEX_ROOT)).canonicalFile == File(root).canonicalFile)
        check(File(access.resolvePath(path)).canonicalPath == current)
        check(resolved == null || resolved == current)
        resolved = current
        check(access.resolvePath(path, false) == access.resolvePath(path) && access.isFile(path))
        return access
    }

    fun observe(item: JsonObject, completing: Boolean, files: FileAccessProvider) {
        if (invalid) return
        try {
            when (item.text("type")) {
                "agentMessage", "reasoning", "userMessage", "plan" -> return
                "fileChange" -> Unit
                else -> error("untracked item")
            }
            val change = (item["changes"] as JsonArray).single() as JsonObject
            val kind = change["kind"] as JsonObject
            check(kind.text("type") == "update" && kind.text("move_path") == null && kind.text("movePath") == null)
            check(!item.text("id").isNullOrBlank())
            if (!completing) {
                check(!completed && started == null && root.startsWith('/'))
                started = item
                val name = requireNotNull(change.text("path"))
                path = if (name.startsWith('/')) name else "$CODEX_ROOT/$name"
                val access = local(files)
                val bytes = access.readBytes(path, 512 * 1024L)
                val after = requireNotNull(expectedUpdate(bytes.decodeToString(throwOnInvalidSequence = true), requireNotNull(change.text("diff"))))
                original = bytes
                expected = sha256Fingerprint(after.encodeToByteArray())
            } else {
                check(started?.get("id") == item["id"] && started?.get("changes") == item["changes"])
                check(item.text("status") == "completed" && local(files).fingerprint(path) == expected)
                started = null
                completed = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            invalid = true
        }
    }

    private var completed = false
    fun ready() = completed && !invalid && started == null && original != null && expected != null

    @Synchronized
    fun restore(files: FileAccessProvider, workspace: String): Boolean {
        if (!ready() || workspace != root) return false
        val bytes = original ?: return false
        return try {
            local(files)
            val target = File(requireNotNull(resolved))
            restoreOriginal(target, bytes, requireNotNull(expected)) { local(files) }.also { restored ->
                if (restored) original = null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
}
