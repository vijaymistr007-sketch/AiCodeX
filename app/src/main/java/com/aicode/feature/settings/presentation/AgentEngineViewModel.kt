package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.agent.domain.codex.CodexProviderStore
import com.aicode.feature.settings.data.repository.AgentEngine
import com.aicode.feature.settings.data.repository.AgentEngineSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 「Agent 引擎」设置页的 ViewModel：读 / 写当前引擎选择与 Codex 自动审批开关。 */
@HiltViewModel
class AgentEngineViewModel @Inject constructor(
    private val repository: AgentEngineSettingsRepository,
    providers: CodexProviderStore
) : ViewModel() {
    val providerList = providers.providers
    val activeProviderId = providers.activeId

    val engine: StateFlow<AgentEngine> = repository.engineFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AgentEngine.CODEX)

    val autoApprove: StateFlow<Boolean> = repository.autoApproveFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val model: StateFlow<String> = repository.modelFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    val effort: StateFlow<String> = repository.effortFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    fun select(engine: AgentEngine) {
        viewModelScope.launch { repository.setEngine(engine) }
    }

    fun setAutoApprove(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoApprove(enabled) }
    }

    fun setShowReasoning(enabled: Boolean) {
        viewModelScope.launch { repository.setShowReasoning(enabled) }
    }

    fun setModel(model: String) {
        viewModelScope.launch { repository.setModel(model.trim()) }
    }

    fun setEffort(effort: String) {
        viewModelScope.launch { repository.setEffort(effort) }
    }
}
