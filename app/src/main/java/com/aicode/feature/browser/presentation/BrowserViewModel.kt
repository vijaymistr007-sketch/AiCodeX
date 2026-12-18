package com.aicode.feature.browser.presentation

import androidx.lifecycle.ViewModel
import com.aicode.feature.agent.domain.tool.browser.BrowserManager
import com.aicode.feature.agent.domain.tool.browser.BrowserWorkspaceState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class BrowserViewModel @Inject constructor(
    val browserManager: BrowserManager,
    internal val workspace: BrowserWorkspaceState
) : ViewModel() {
    internal val handoff = workspace.handoff
}
