package com.aicode.feature.agent.domain.codex

import android.util.Base64
import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CodexPromptRepository @Inject constructor(private val engine: LinuxContainerEngine) {
    private suspend fun execute(command: String): String {
        val result = engine.runCommandSyncWithExit(command, timeoutMs = 15000L)
        check(result.exitCode == 0 && !result.outputTruncated)
        return result.output.trim()
    }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    private suspend fun mcp(args: String): String {
        val program = engine.prepareCodex(engine.selectedProfile())
        return execute("${quote(program)} mcp $args")
    }

    suspend fun servers(): List<String> {
        val array = JSONArray(mcp("list --json"))
        return List(array.length()) { array.getJSONObject(it).getString("name") }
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
        val pattern = if (skill) "~/.agents/skills/*/SKILL.md" else "~/.codex/agents/*.toml"
        return execute("for f in $pattern; do if [ -f \"\$f\" ]; then echo \"\$f\"; fi; done")
            .lines().map { it.removeSuffix("/SKILL.md").substringAfterLast('/').removeSuffix(".toml") }
            .filter(::valid).sorted()
    }

    private fun path(name: String, skill: Boolean): String {
        require(valid(name))
        return if (skill) "~/.agents/skills/$name/SKILL.md" else "~/.codex/agents/$name.toml"
    }

    suspend fun read(name: String? = null, skill: Boolean = false): String {
        val file = name?.let { path(it, skill) } ?: "~/.codex/AGENTS.md"
        val encoded = execute("if [ -e $file ]; then base64 < $file; fi")
        return Base64.decode(encoded, Base64.DEFAULT).decodeToString(throwOnInvalidSequence = true)
    }

    suspend fun delete(name: String, skill: Boolean) {
        execute("rm ${path(name, skill)}")
    }

    suspend fun save(text: String, name: String? = null, skill: Boolean = false, create: Boolean = false) {
        val file = name?.let { path(it, skill) } ?: "~/.codex/AGENTS.md"
        val data = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)
        require(data.length <= 100000)
        val guard = if (create) "test ! -e $file && " else ""
        execute("umask 077; mkdir -p ${file.substringBeforeLast('/')} && ${guard}t=\$(mktemp $file.XXXXXX) && printf '%s' '$data' | base64 -d > \"\$t\" && mv \"\$t\" $file")
    }
}
