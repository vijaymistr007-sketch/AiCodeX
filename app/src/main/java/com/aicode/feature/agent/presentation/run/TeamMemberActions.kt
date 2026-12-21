package com.aicode.feature.agent.presentation.run

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class MemberDelivery {
    Idle, Sending, Stopping, Relayed, Delivered, DeliveredWithoutLog, StopRequested, Unconfirmed
}

internal data class MemberActionState(
    val draft: String = "",
    val turnId: String? = null,
    val delivery: MemberDelivery = MemberDelivery.Idle
) {
    val busy get() = delivery == MemberDelivery.Sending || delivery == MemberDelivery.Stopping
}

internal class TeamMemberActions(private val scope: CoroutineScope) {
    private val states = MutableStateFlow<Map<Pair<String, String>, MemberActionState>>(emptyMap())
    val entries = states.asStateFlow()

    fun draft(key: Pair<String, String>, text: String) {
        states.update { all ->
            val state = all[key] ?: MemberActionState()
            all + (key to state.copy(draft = text))
        }
    }

    fun clearNotice(key: Pair<String, String>) {
        states.update { all ->
            val state = all[key] ?: return@update all
            if (state.busy) all else all + (key to state.copy(delivery = MemberDelivery.Idle))
        }
    }

    fun forget(sessionId: String) {
        states.update { all -> all.filterKeys { it.first != sessionId } }
    }

    fun submit(
        key: Pair<String, String>, turnId: String?, stop: Boolean,
        execute: suspend (String) -> MemberDelivery
    ) {
        val state = states.value[key] ?: MemberActionState()
        if (state.busy || state.delivery == MemberDelivery.Unconfirmed || (!stop && state.draft.isBlank())) return
        if (stop && (turnId.isNullOrBlank() ||
                (state.delivery == MemberDelivery.StopRequested && state.turnId == turnId))) return
        val pending = state.copy(turnId = turnId, delivery = if (stop) MemberDelivery.Stopping else MemberDelivery.Sending)
        while (true) {
            val all = states.value
            if ((all[key] ?: MemberActionState()) != state) return
            if (states.compareAndSet(all, all + (key to pending))) break
        }
        scope.launch {
            var result = MemberDelivery.Unconfirmed
            try {
                result = execute(state.draft.trim())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 请求可能已送达，不将未确认的写入自动转入下一轮。
            } finally {
                states.update { current ->
                    val latest = current[key] ?: return@update current
                    if (!latest.busy || latest.turnId != turnId) return@update current
                    val clear = !stop && result != MemberDelivery.Unconfirmed && latest.draft == state.draft
                    current + (key to latest.copy(draft = if (clear) "" else latest.draft, delivery = result))
                }
            }
        }
    }
}
