package com.aicode.feature.agent.domain.codex

import com.google.gson.annotations.SerializedName

data class CodexModelProfile(
    @SerializedName("contextWindow") val contextWindow: Int? = null,
    @SerializedName("inputWindow") val inputWindow: Int? = null,
    @SerializedName("outputWindow") val outputWindow: Int? = null,
    @SerializedName("inputPrice") val inputPrice: Double? = null,
    @SerializedName("outputPrice") val outputPrice: Double? = null,
    @SerializedName("cacheRead") val cacheRead: Double? = null,
    @SerializedName("cacheWrite") val cacheWrite: Double? = null,
    @SerializedName("imageInput") val imageInput: Boolean = false,
    @SerializedName("imageOutput") val imageOutput: Boolean = false,
    @SerializedName("tools") val tools: Boolean = true,
    @SerializedName("reasoning") val reasoning: Boolean = true,
    @SerializedName("canDisable") val canDisable: Boolean = false,
    @SerializedName("efforts") val efforts: Set<String> = emptySet()
)

internal fun CodexModelProfile?.cliEfforts(): List<String> {
    val profile = this
    return buildList {
        add("")
        if (profile?.reasoning == false) return@buildList
        if (profile?.canDisable == true) add("none")
        val configured = profile?.efforts.orEmpty()
        if (configured.isEmpty()) {
            addAll(listOf("low", "medium", "high", "xhigh"))
        } else {
            listOf("minimal", "low", "medium", "high", "xhigh", "max").filterTo(this) { it in configured }
        }
    }
}
