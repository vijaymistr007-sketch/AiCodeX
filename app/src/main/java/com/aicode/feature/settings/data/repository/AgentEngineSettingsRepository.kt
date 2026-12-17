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

/** 聊天使用的 Agent 引擎。 */
enum class AgentEngine(val id: String) {
    /** AiCodeX 自带引擎（OpenAI / Anthropic / Gemini 协议）。 */
    DSH("dsh"),

    /** 外部 Codex CLI（`codex app-server`，JSON-RPC over stdio）。 */
    CODEX("codex");

    companion object {
        fun fromId(id: String?): AgentEngine = entries.firstOrNull { it.id == id } ?: CODEX
    }
}

/**
 * 持久化「Agent 引擎」选择。默认 [AgentEngine.CODEX]（只做 Codex 引擎）。
 */
@Singleton
class AgentEngineSettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        val ENGINE_KEY = stringPreferencesKey("agent_engine")
        val AUTO_APPROVE_KEY = booleanPreferencesKey("codex_auto_approve")
        val SHOW_REASONING = booleanPreferencesKey("show_reasoning_summary")
        val MODEL_KEY = stringPreferencesKey("codex_model")
        val EFFORT_KEY = stringPreferencesKey("codex_effort")
    }

    val engineFlow: Flow<AgentEngine> = context.agentEngineDataStore.data.map {
        AgentEngine.fromId(it[ENGINE_KEY])
    }

    val showReasoning = context.agentEngineDataStore.data.map { it[SHOW_REASONING] ?: true }

    suspend fun setShowReasoning(enabled: Boolean) {
        context.agentEngineDataStore.edit { it[SHOW_REASONING] = enabled }
    }

    suspend fun setEngine(engine: AgentEngine) {
        context.agentEngineDataStore.edit { it[ENGINE_KEY] = engine.id }
    }

    suspend fun current(): AgentEngine = engineFlow.first()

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
