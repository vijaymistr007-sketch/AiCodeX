package com.aicode.feature.agent.presentation.run

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class SessionModel(val providerId: String?, val model: String, val effort: String, val fast: Boolean = false)

internal val SessionModel?.providerOverride: Pair<Boolean, String?>
    get() = (this != null) to this?.providerId

internal class SessionModelStore(context: Context) {
    private val preferences = context.getSharedPreferences("chat_session_models", Context.MODE_PRIVATE)

    fun read(sessionId: String): SessionModel? {
        if (sessionId.isBlank()) return null
        val value = preferences.getString(sessionId, null) ?: return null
        return Json.decodeFromString<SessionModel>(value)
    }

    fun save(sessionId: String, selection: SessionModel?) {
        require(sessionId.isNotBlank())
        preferences.edit().putString(sessionId, selection?.let { Json.encodeToString(it) }).apply()
    }
}
