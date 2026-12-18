package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.agent.domain.codex.CodexAppServerClient
import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.*

@HiltViewModel
class LiveTerminalViewModel @Inject constructor(private val engine: LinuxContainerEngine) : ViewModel() {
    internal data class State(val status: String = "未启动", val running: Boolean = false, val ready: Boolean = false)
    private val current = MutableStateFlow(State())
    internal val state = current.asStateFlow()
    private val text = MutableStateFlow("")
    internal val output = text.asStateFlow()
    private var job: Job? = null
    private var requests = Channel<Pair<String, JsonObject>>(16)

    internal fun write(value: String) = requests.trySend("process/writeStdin" to buildJsonObject {
        put("deltaBase64", Base64.getEncoder().encodeToString(value.toByteArray()))
    }).isSuccess

    internal fun resize(rows: Int, cols: Int) = requests.trySend("process/resizePty" to buildJsonObject {
        put("size", size(rows, cols))
    }).isSuccess

    private fun size(rows: Int, cols: Int) = buildJsonObject { put("rows", rows); put("cols", cols) }

    internal fun stop() { job?.cancel() }

    internal fun start(cwd: String, rows: Int, cols: Int) {
        if (current.value.running) return
        val queue = Channel<Pair<String, JsonObject>>(16)
        requests = queue
        current.value = State("正在启动…", true)
        text.value = ""
        job = viewModelScope.launch {
            var result = "已停止"
            try {
                result = withContext(Dispatchers.IO) {
                    val client = CodexAppServerClient(engine, null, runtimeProfile = engine.selectedProfile())
                    val handle = UUID.randomUUID().toString()
                    val exit = CompletableDeferred<String>()
                    val buffer = TerminalBuffer()
                    var spawning = false
                    val id = buildJsonObject { put("processHandle", handle) }
                    try {
                        client.processNotification = listener@{ method, params ->
                            if (params["processHandle"] != JsonPrimitive(handle) || exit.isCompleted) return@listener
                            try {
                                if (method == "process/outputDelta") {
                                    text.value = buffer.append(params)
                                } else {
                                    text.value = buffer.finish(params)
                                    exit.complete("已退出 · 退出码 ${params["exitCode"]}")
                                }
                            } catch (e: Exception) {
                                exit.completeExceptionally(IllegalStateException("终端输出格式错误", e))
                            }
                        }
                        client.initialize()
                        spawning = true
                        client.request("process/spawn", buildJsonObject {
                            put("processHandle", handle)
                            put("command", buildJsonArray { add("/bin/sh"); add("-i") })
                            put("cwd", cwd)
                            put("tty", true)
                            put("streamStdin", true)
                            put("streamStdoutStderr", true)
                            put("timeoutMs", JsonNull)
                            put("outputBytesCap", JsonNull)
                            put("env", buildJsonObject { put("TERM", "dumb") })
                            put("size", size(rows, cols))
                        })
                        current.value = State("运行中", true, true)
                        var end: String? = null
                        while (end == null) {
                            end = select<String?> {
                                exit.onAwait { it }
                                client.disconnected.onAwait { "连接已断开 · $it" }
                                queue.onReceive { (method, args) ->
                                    try {
                                        client.request(method, JsonObject(id + args))
                                        current.value = State("运行中", true, true)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        current.value = State(e.message ?: "操作失败", true, true)
                                    }
                                    null
                                }
                            }
                        }
                        checkNotNull(end)
                    } finally {
                        current.value = State("正在关闭…", true)
                        withContext(NonCancellable) {
                            if (spawning && (!exit.isCompleted || exit.isCancelled) && !client.disconnected.isCompleted) {
                                runCatching { withTimeout(3000) { client.request("process/kill", id) } }
                                    .onFailure { result = "连接已关闭，未确认进程终止" }
                            }
                            client.close()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                result = e.message ?: "终端启动失败"
            } finally {
                queue.cancel()
                current.value = State(result)
            }
        }
    }
}

private class TerminalBuffer {
    private val history = StringBuilder()
    private val tails = mutableMapOf<String, ByteArray>()
    private val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE)
    private val ansi = Regex("\u001b\\[[0-?]*[ -/]*[@-~]")

    fun append(params: JsonObject): String {
        val stream = params.getValue("stream").jsonPrimitive.content
        val bytes = Base64.getDecoder().decode(params.getValue("deltaBase64").jsonPrimitive.content)
        val input = ByteBuffer.wrap((tails[stream] ?: byteArrayOf()) + bytes)
        val chars = CharBuffer.allocate(input.remaining())
        decoder.reset().decode(input, chars, false)
        tails[stream] = ByteArray(input.remaining()).also { input.get(it) }
        chars.flip()
        history.append(chars.toString())
        if (params["capReached"] == JsonPrimitive(true)) history.append("\n[$stream 已截断]\n")
        return render()
    }

    fun finish(params: JsonObject): String {
        tails.values.forEach { history.append(it.toString(Charsets.UTF_8)) }
        for (stream in listOf("stdout", "stderr")) {
            history.append(params[stream]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
        if (params["outputDrainTimedOut"] == JsonPrimitive(true)) history.append("\n[输出收集超时]")
        return render()
    }

    private fun render(): String {
        if (history.length > 32768) history.delete(0, history.length - 32768)
        return ansi.replace(history, "").replace("\r\n", "\n").replace('\r', '\n')
    }
}
