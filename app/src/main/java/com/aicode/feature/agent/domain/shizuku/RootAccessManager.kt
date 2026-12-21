package com.aicode.feature.agent.domain.shizuku

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.core.datastore.preferencesCorruptionHandler
import com.aicode.feature.agent.domain.container.BoundedOutput
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private val Context.rootAccessDataStore by preferencesDataStore(
    name = "root_access_prefs",
    corruptionHandler = preferencesCorruptionHandler
)

enum class RootAccessState {
    CHECKING,
    DISABLED,
    REQUESTING,
    GRANTED,
    DENIED,
    UNAVAILABLE
}

data class RootCommandResult(val output: String, val exitCode: Int, val timedOut: Boolean = false)

@Singleton
class RootAccessManager @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        val ENABLED_KEY = booleanPreferencesKey("root_access_enabled")
        val EXECUTION_MODE_KEY = stringPreferencesKey("root_execution_mode")
        const val MAX_COMMAND_LENGTH = 16_384
        const val MAX_OUTPUT_CHARS = 40_000
        const val PROBE_TIMEOUT_MS = 60_000L
        const val COMMAND_TIMEOUT_MS = 120_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val _state = MutableStateFlow(RootAccessState.CHECKING)
    val state: StateFlow<RootAccessState> = _state.asStateFlow()
    private val _executionMode = MutableStateFlow(RootExecutionMode.CONFIRM_EACH)
    val executionModeState: StateFlow<RootExecutionMode> = _executionMode.asStateFlow()

    init {
        scope.launch {
            mutex.withLock {
                val preferences = context.rootAccessDataStore.data.first()
                _executionMode.value = preferences[EXECUTION_MODE_KEY]?.let {
                    runCatching { RootExecutionMode.valueOf(it) }.getOrNull()
                } ?: RootExecutionMode.CONFIRM_EACH
                _state.value = if (preferences[ENABLED_KEY] == true) {
                    RootAccessState.GRANTED
                } else {
                    RootAccessState.DISABLED
                }
            }
        }
    }

    suspend fun requestRoot(): RootAccessState = mutex.withLock {
        _state.value = RootAccessState.REQUESTING
        context.rootAccessDataStore.edit { it[EXECUTION_MODE_KEY] = RootExecutionMode.CONFIRM_EACH.name }
        _executionMode.value = RootExecutionMode.CONFIRM_EACH
        val result = withContext(Dispatchers.IO) { runAsRoot("id -u", PROBE_TIMEOUT_MS) }
        val next = when {
            result == null -> RootAccessState.UNAVAILABLE
            result.timedOut -> RootAccessState.DENIED
            result.exitCode == 0 && result.output.trim() == "0" -> RootAccessState.GRANTED
            result.exitCode == 127 -> RootAccessState.UNAVAILABLE
            else -> RootAccessState.DENIED
        }
        saveState(next)
        next
    }

    suspend fun disableRoot() = mutex.withLock {
        context.rootAccessDataStore.edit { it[EXECUTION_MODE_KEY] = RootExecutionMode.CONFIRM_EACH.name }
        _executionMode.value = RootExecutionMode.CONFIRM_EACH
        saveState(RootAccessState.DISABLED)
    }

    suspend fun executionMode() = _executionMode.value

    suspend fun setExecutionMode(mode: RootExecutionMode): Boolean = mutex.withLock {
        if (mode != RootExecutionMode.CONFIRM_EACH && _state.value != RootAccessState.GRANTED) return@withLock false
        context.rootAccessDataStore.edit { it[EXECUTION_MODE_KEY] = mode.name }
        _executionMode.value = mode
        true
    }

    suspend fun isEnabled(): Boolean {
        val current = if (_state.value in setOf(RootAccessState.CHECKING, RootAccessState.REQUESTING)) {
            state.first { it !in setOf(RootAccessState.CHECKING, RootAccessState.REQUESTING) }
        } else {
            _state.value
        }
        return current == RootAccessState.GRANTED
    }

    suspend fun execute(command: String, expectedMode: RootExecutionMode): RootCommandResult {
        require(command.isNotBlank() && command.length <= MAX_COMMAND_LENGTH)
        mutex.withLock {
            check(_executionMode.value == expectedMode) { "Android Root permission mode changed" }
            if (_state.value != RootAccessState.GRANTED) throw IOException("Android Root access is not enabled")
        }
        val probe = withContext(Dispatchers.IO) { runAsRoot("id -u", PROBE_TIMEOUT_MS) }
        if (probe == null || probe.exitCode != 0 || probe.output.trim() != "0") {
            mutex.withLock {
                if (_state.value == RootAccessState.GRANTED) {
                    saveState(if (probe == null || probe.exitCode == 127) RootAccessState.UNAVAILABLE else RootAccessState.DENIED)
                }
            }
            throw IOException("Android Root authorization is unavailable or denied")
        }
        mutex.withLock {
            if (_state.value != RootAccessState.GRANTED || _executionMode.value != expectedMode) {
                throw IOException("Android Root permission changed before execution")
            }
        }
        return withContext(Dispatchers.IO) {
            runAsRoot(command, COMMAND_TIMEOUT_MS) ?: throw IOException("Cannot start the Android su process")
        }
    }

    private suspend fun saveState(state: RootAccessState) {
        context.rootAccessDataStore.edit {
            it[ENABLED_KEY] = state == RootAccessState.GRANTED
            if (state != RootAccessState.GRANTED) it[EXECUTION_MODE_KEY] = RootExecutionMode.CONFIRM_EACH.name
        }
        if (state != RootAccessState.GRANTED) _executionMode.value = RootExecutionMode.CONFIRM_EACH
        _state.value = state
    }

    private fun runAsRoot(command: String, timeoutMs: Long): RootCommandResult? {
        val process = try {
            ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        } catch (_: IOException) {
            return null
        }
        val output = BoundedOutput.hardCapped(MAX_OUTPUT_CHARS)
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { stream ->
                    val buffer = CharArray(4_096)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        output.append(String(buffer, 0, count))
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val completed = try {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            process.destroyForcibly()
            Thread.currentThread().interrupt()
            throw interrupted
        }
        if (!completed) process.destroyForcibly()
        reader.join(1_000L)
        return RootCommandResult(
            output = output.build(),
            exitCode = if (completed) process.exitValue() else 124,
            timedOut = !completed
        )
    }
}
