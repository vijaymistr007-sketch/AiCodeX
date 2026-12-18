package com.aicode.feature.settings.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aicode.core.datastore.preferencesCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.agentEngineDataStore by preferencesDataStore(
    name = "agent_engine_prefs",
    corruptionHandler = preferencesCorruptionHandler
)

@Singleton
class AgentEngineSettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        val AUTO_APPROVE_KEY = booleanPreferencesKey("codex_auto_approve")
        val SHOW_REASONING = booleanPreferencesKey("show_reasoning_summary")
        val MODEL_KEY = stringPreferencesKey("codex_model")
        val EFFORT_KEY = stringPreferencesKey("codex_effort")
    }

    val showReasoning = context.agentEngineDataStore.data.map { it[SHOW_REASONING] ?: true }

    suspend fun setShowReasoning(enabled: Boolean) {
        context.agentEngineDataStore.edit { it[SHOW_REASONING] = enabled }
    }

    /** Codex 审批是否自动放行（默认 true）。 */
    val autoApproveFlow: Flow<Boolean> = context.agentEngineDataStore.data.map {
        it[AUTO_APPROVE_KEY] ?: true
    }

    suspend fun setAutoApprove(enabled: Boolean) {
        context.agentEngineDataStore.edit { it[AUTO_APPROVE_KEY] = enabled }
    }

    suspend fun autoApprove(): Boolean = autoApproveFlow.first()

    /** Codex 模型（空串 = 用 Codex 默认）。 */
    val modelFlow: Flow<String> = context.agentEngineDataStore.data.map { it[MODEL_KEY] ?: "" }

    /** Codex 推理强度（空串 = 用模型默认）。 */
    val effortFlow: Flow<String> = context.agentEngineDataStore.data.map { it[EFFORT_KEY] ?: "" }

    suspend fun setModel(model: String) {
        context.agentEngineDataStore.edit { it[MODEL_KEY] = model }
    }

    suspend fun setEffort(effort: String) {
        context.agentEngineDataStore.edit { it[EFFORT_KEY] = effort }
    }

    suspend fun model(): String = modelFlow.first()

    suspend fun effort(): String = effortFlow.first()
}
