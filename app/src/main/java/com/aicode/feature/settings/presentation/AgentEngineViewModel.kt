package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.agent.domain.codex.CodexProviderStore
import com.aicode.feature.settings.data.repository.AgentEngineSettingsRepository
import com.aicode.feature.settings.data.repository.GeneralSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AgentEngineViewModel @Inject constructor(
    private val repository: AgentEngineSettingsRepository,
    private val preferences: GeneralSettingsRepository,
    providers: CodexProviderStore
) : ViewModel() {
    val providerList = providers.providers
    val activeProviderId = providers.activeId
    val compactPercent = preferences.compactionThresholdPercentFlow
    val goalTokens = preferences.goalMaxTokensFlow
    val networkRetries = preferences.maxNetworkRetriesFlow

    fun setCompactPercent(value: Int) {
        viewModelScope.launch { preferences.setCompactionThresholdPercent(value) }
    }

    fun setGoalTokens(value: Int) {
        viewModelScope.launch { preferences.setGoalMaxTokens(value) }
    }

    fun setNetworkRetries(value: Int) {
        viewModelScope.launch { preferences.setMaxNetworkRetries(value) }
    }

    val autoApprove: StateFlow<Boolean> = repository.autoApproveFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val model: StateFlow<String> = repository.modelFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    val effort: StateFlow<String> = repository.effortFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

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
