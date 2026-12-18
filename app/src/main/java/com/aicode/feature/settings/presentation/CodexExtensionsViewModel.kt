package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import com.aicode.feature.agent.domain.codex.CodexPromptRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class CodexExtensionsViewModel @Inject constructor(val repository: CodexPromptRepository) : ViewModel()
