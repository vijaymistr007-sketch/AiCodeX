package com.aicode.feature.agent.domain.provider

/** 重试错误的用户可见类别，用于 UI 展示具体原因（而非笼统的「网络波动」）。 */
enum class RetryErrorKind {
    RATE_LIMIT,
    SERVER_OVERLOADED,
    SERVER_ERROR,
    TIMEOUT,
    CONNECTION_REFUSED,
    DNS_FAILED,
    CONNECTION_RESET,
    SSL_ERROR,
    NETWORK,
    UNKNOWN
}

/**
 * 一次重试对应的错误摘要，随 Retrying 事件一路透传到 UI。
 * [statusCode] 为 HTTP 状态码（如 429/500），非 HTTP 错误为 null。
 */
data class RetryErrorInfo(
    val kind: RetryErrorKind,
    val statusCode: Int? = null
)
