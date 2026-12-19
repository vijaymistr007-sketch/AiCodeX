package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.agent.domain.shizuku.RootAccessManager
import com.aicode.feature.agent.domain.shizuku.RootAccessState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class RootAccessViewModel @Inject constructor(
    private val rootAccessManager: RootAccessManager
) : ViewModel() {
    val state: StateFlow<RootAccessState> = rootAccessManager.state

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) rootAccessManager.requestRoot() else rootAccessManager.disableRoot()
        }
    }
}
