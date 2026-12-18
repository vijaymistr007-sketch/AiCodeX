package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import com.aicode.feature.agent.domain.codex.CodexPromptRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class CodexExtensionsViewModel @Inject constructor(val repository: CodexPromptRepository) : ViewModel() {
    internal fun failureMessage(e: Exception, fallback: String): String =
        (e as? com.aicode.feature.agent.domain.codex.CodexSettingsException)?.message
            ?.takeIf { it.isNotBlank() } ?: fallback

    internal fun validAddress(value: String): Boolean = try {
        val uri = java.net.URI(value)
        uri.scheme in listOf("http", "https") && !uri.host.isNullOrBlank() && uri.port <= 65535
    } catch (_: java.net.URISyntaxException) {
        false
    }
}
