package com.aicode.feature.settings.presentation

import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class DoctorState(val running: Boolean = false, val summary: String? = null)

private val tools = listOf("git", "bash", "rg", "python3", "node", "npm", "bwrap")

internal suspend fun diagnoseCodex(engine: LinuxContainerEngine): String = withContext(Dispatchers.IO) {
    val profile = engine.selectedProfile()
    if (!engine.isContainerInstalled()) return@withContext "容器未就绪"
    val program = engine.prepareCodex(profile)
    val host = "${program.substringBeforeLast('/')}/codex-code-mode-host"
    check(engine.selectedProfile() == profile)
    // 在容器内过滤报告，避免配置和错误详情进入命令输出。
    val command = """
        for tool in ${tools.joinToString(" ")}; do
            command -v "${'$'}tool" >/dev/null 2>&1 && echo "ok:${'$'}tool"
        done
        '$host' --help </dev/null >/dev/null 2>&1 && echo 'ok:host'
        '$program' doctor --json 2>/dev/null | {
            if command -v jq >/dev/null 2>&1; then
                jq -rs 'select(length == 1) | .[0].overallStatus |
                    select(. == "pass" or . == "warn" or . == "fail") | "doctor:" + .' 2>/dev/null || true
            else
                awk -F '"' '/"overallStatus"[[:space:]]*:/ {
                    for (i = 2; i <= NF - 2; i += 2)
                        if (${'$'}i == "overallStatus" && ${'$'}(i+1) ~ /^[[:space:]]*:[[:space:]]*$/ && ${'$'}(i+2) ~ /^(pass|warn|fail)$/)
                            print "doctor:" ${'$'}(i+2)
                }'
            fi
        }
    """.trimIndent()
    val result = engine.runCommandSyncIfReady(command, null, 20000L)
        ?: return@withContext "容器未就绪"
    check(engine.selectedProfile() == profile && result.exitCode == 0 && !result.outputTruncated)
    val lines = result.output.lines().toSet()
    val status = when {
        "doctor:fail" in lines -> "未通过"
        "doctor:warn" in lines -> "有警告"
        "doctor:pass" in lines -> "通过"
        else -> "无法检测"
    }
    val missing = tools.filterNot { "ok:$it" in lines }
    val detail = if (missing.isEmpty()) "基础工具齐全" else "缺少 ${missing.joinToString("、")}"
    val hostStatus = if ("ok:host" in lines) "正常" else "无法启动"
    "CLI $status · codex-code-mode-host $hostStatus · $detail"
}
