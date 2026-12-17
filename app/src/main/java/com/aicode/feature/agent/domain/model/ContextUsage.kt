package com.aicode.feature.agent.domain.model

data class ContextUsage(
    val inputTokens: Int,
    val inputBudget: Int,
    val estimated: Boolean
)

data class ContextUsageEstimate(
    val providerId: String,
    val model: String,
    val usage: ContextUsage
)
