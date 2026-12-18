package com.aicode.feature.agent.domain.codex

import android.util.Base64
import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import org.json.JSONArray
import org.json.JSONException
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

class CodexSettingsException(message: String) : Exception(message)

@Singleton
class CodexPromptRepository @Inject constructor(private val engine: LinuxContainerEngine) {
    private suspend fun execute(command: String, cli: Boolean = false): String = withContext(Dispatchers.IO) {
        val profile = engine.selectedProfile()
        val script = try {
            if (cli) "exec ${quote(engine.prepareCodex(profile))} mcp $command" else {
                if (profile.isBuiltin) engine.ensureInstalledFor(profile)
                command
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw CodexSettingsException(if (cli) "无法准备 Codex CLI，请在 Codex 登录页检查环境。" else "容器初始化失败，请检查内置镜像和可用存储空间。")
        }
        val process = try {
            val init = "umask 077; export CODEX_HOME=\"\${CODEX_HOME:-\$HOME/.codex}\"; mkdir -p \"\$CODEX_HOME\" || exit 1; "
            engine.startStdioProcess("/bin/sh", listOf("-c", init + script), null, profile = profile)
        } catch (_: Exception) {
            throw CodexSettingsException("启动失败，请在“容器与镜像”中检查当前容器。")
        }
        try {
            process.outputStream.close()
            val output = async { process.inputStream.bufferedReader().use { it.readText() } }
            val diagnostics = async { process.errorStream.bufferedReader().use { it.readText() } }
            if (!process.waitFor(30, TimeUnit.SECONDS)) throw CodexSettingsException("容器响应超时，请稍后重试。")
            val code = process.exitValue()
            val error = diagnostics.await()
            if (code != 0) throw CodexSettingsException(when {
                error.contains("Permission denied", true) -> "没有读写权限，请检查容器主目录权限。"
                error.contains("config.toml", true) -> "请检查 ~/.codex/config.toml 的格式和权限。"
                code == 127 -> "缺少运行组件，请检查当前容器和内置 CLI。"
                cli -> "Codex MCP 命令失败（退出码 $code），请检查服务器配置。"
                else -> "读写指令文件失败（退出码 $code），请检查容器目录。"
            })
            output.await().trim()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    private suspend fun mcp(args: String): String = execute(args, cli = true)

    suspend fun servers(): List<String> {
        try {
            val array = JSONArray(mcp("list --json"))
            return List(array.length()) { array.getJSONObject(it).getString("name") }
        } catch (_: JSONException) {
            throw CodexSettingsException("无法解析服务器列表，请检查 Codex CLI 版本。")
        }
    }

    suspend fun server(name: String, spec: String?) {
        require(valid(name))
        if (spec == null) {
            mcp("remove $name")
            return
        }
        val lines = spec.trim().lines()
        val args = if (lines.first().matches(Regex("https?://\\S+"))) {
            require(lines.size == 1)
            "--url ${quote(lines.first())}"
        } else "-- " + lines.joinToString(" ", transform = ::quote)
        mcp("add $name $args")
    }

    fun valid(name: String) = name.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_-]{0,127}"))

    suspend fun names(skill: Boolean): List<String> {
        val pattern = if (skill) "~/.agents/skills/*/SKILL.md" else "\"\$CODEX_HOME\"/agents/*.toml"
        return execute("for f in $pattern; do if [ -f \"\$f\" ]; then echo \"\$f\"; fi; done")
            .lines().map { it.removeSuffix("/SKILL.md").substringAfterLast('/').removeSuffix(".toml") }
            .filter(::valid).sorted()
    }

    private fun path(name: String, skill: Boolean): String {
        require(valid(name))
        return if (skill) "~/.agents/skills/$name/SKILL.md" else "\"\$CODEX_HOME\"/agents/$name.toml"
    }

    suspend fun read(name: String? = null, skill: Boolean = false): String {
        val file = name?.let { path(it, skill) } ?: "\"\$CODEX_HOME\"/AGENTS.md"
        val encoded = execute("if [ -e $file ]; then base64 < $file; fi")
        return Base64.decode(encoded, Base64.DEFAULT).decodeToString(throwOnInvalidSequence = true)
    }

    suspend fun delete(name: String, skill: Boolean) {
        execute("rm ${path(name, skill)}")
    }

    suspend fun save(text: String, name: String? = null, skill: Boolean = false, create: Boolean = false) {
        val file = name?.let { path(it, skill) } ?: "\"\$CODEX_HOME\"/AGENTS.md"
        val data = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)
        require(data.length <= 100000)
        val guard = if (create) "test ! -e $file && " else ""
        execute("umask 077; mkdir -p ${file.substringBeforeLast('/')} && ${guard}t=\$(mktemp $file.XXXXXX) && printf '%s' '$data' | base64 -d > \"\$t\" && mv \"\$t\" $file")
    }
}
