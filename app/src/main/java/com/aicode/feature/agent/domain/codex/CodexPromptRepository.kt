package com.aicode.feature.agent.domain.codex

import android.util.Base64
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Codex 的全局提示词：读写容器里的 `~/.codex/AGENTS.md`。
 *
 * Codex 会把 `~/.codex/AGENTS.md` 作为全局指令拼进每个线程的上下文；
 * 项目根目录的 `AGENTS.md` 仍然优先于它。
 */
@Singleton
class CodexPromptRepository @Inject constructor(
    private val containerEngine: LinuxContainerEngine
) {

    private companion object {
        const val TAG = "CodexPrompt"
        const val PATH = "~/.codex/AGENTS.md"
    }

    suspend fun read(): String = runCatching {
        containerEngine.runCommandSync("cat $PATH 2>/dev/null || true", timeoutMs = 15_000L).trim()
    }.getOrElse { e ->
        FileLogger.w(TAG, "读取 Codex 提示词失败: ${e.message}")
        ""
    }

    suspend fun write(text: String): Boolean = runCatching {
        val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val result = containerEngine.runCommandSyncWithExit(
            "mkdir -p ~/.codex && echo '$b64' | base64 -d > $PATH",
            timeoutMs = 15_000L
        )
        result.exitCode == 0
    }.getOrElse { e ->
        FileLogger.w(TAG, "写入 Codex 提示词失败: ${e.message}")
        false
    }
}
