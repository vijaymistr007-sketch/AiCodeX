package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.agent.domain.container.CodexCliRelease
import com.aicode.feature.agent.domain.container.CodexCliUpdater
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CodexCliUpdateViewModel @Inject constructor(
    private val updater: CodexCliUpdater
) : ViewModel() {
    enum class Phase { Idle, Checking, Available, Latest, Installing, Updated, CheckFailed, InstallFailed }

    data class State(val phase: Phase, val release: CodexCliRelease? = null) {
        val busy get() = phase == Phase.Checking || phase == Phase.Installing
    }

    private val mutableState = MutableStateFlow(State(Phase.Idle))
    val state = mutableState.asStateFlow()

    fun perform(displayed: State) {
        if (displayed.busy) return
        val target = when (displayed.phase) {
            Phase.Available, Phase.InstallFailed -> displayed.release ?: return
            else -> null
        }
        val pending = if (target == null) State(Phase.Checking) else State(Phase.Installing, target)
        if (!mutableState.compareAndSet(displayed, pending)) return
        viewModelScope.launch {
            mutableState.value = try {
                if (target == null) {
                    val release = updater.check()
                    State(if (release.available) Phase.Available else Phase.Latest, release)
                } else {
                    updater.install(target)
                    State(Phase.Updated, target)
                }
            } catch (e: CancellationException) {
                mutableState.value = displayed
                throw e
            } catch (_: Exception) {
                if (target == null) State(Phase.CheckFailed) else State(Phase.InstallFailed, target)
            }
        }
    }
}
