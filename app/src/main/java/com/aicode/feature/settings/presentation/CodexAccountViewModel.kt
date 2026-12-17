package com.aicode.feature.settings.presentation

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.R
import com.aicode.feature.agent.domain.codex.CodexBackend
import com.aicode.feature.agent.domain.codex.CodexEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject

/** 当前登录的 Codex 账号信息。 */
data class CodexAccountInfo(
    val email: String?,
    val planType: String?,
    val type: String?
)

/** 进行中的设备码登录信息。 */
data class CodexLoginInfo(
    val loginId: String?,
    val authUrl: String?,
    val deviceCode: String?
)

/** 单个额度窗口。 */
data class CodexRateWindow(
    val key: String,
    val usedPercent: Int?,
    val windowMinutes: Int?,
    val resetsAt: Long?
)

/** 账号额度摘要。 */
data class CodexRateLimits(
    val planType: String?,
    val windows: List<CodexRateWindow>,
    val credits: String?
)

/** 「Codex 登录」设置页的 ViewModel：账号状态、设备码登录、额度与 CLI 安装。 */
@HiltViewModel
class CodexAccountViewModel @Inject constructor(
    private val codexBackend: CodexBackend,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    private val _detection = MutableStateFlow<CodexBackend.Detection?>(null)
    val detection: StateFlow<CodexBackend.Detection?> = _detection.asStateFlow()

    private val _account = MutableStateFlow<CodexAccountInfo?>(null)
    val account: StateFlow<CodexAccountInfo?> = _account.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _login = MutableStateFlow<CodexLoginInfo?>(null)
    val login: StateFlow<CodexLoginInfo?> = _login.asStateFlow()

    private val _rateLimits = MutableStateFlow<CodexRateLimits?>(null)
    val rateLimits: StateFlow<CodexRateLimits?> = _rateLimits.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        viewModelScope.launch {
            codexBackend.ensureClient()
            launch { collectEvents() }
            refreshInternal()
        }
    }

    private suspend fun collectEvents() {
        codexBackend.events().collect { event ->
            when (event) {
                is CodexEvent.LoginCompleted -> {
                    if (event.success) {
                        _login.value = null
                        _message.value = context.getString(R.string.codex_login_login_success)
                        refreshAccount()
                    } else {
                        _login.value = null
                        _message.value = context.getString(
                            R.string.codex_login_login_error,
                            event.error ?: context.getString(R.string.codex_login_unknown)
                        )
                    }
                }
                is CodexEvent.AccountUpdated -> {
                    _account.value = parseAccount(event.account)
                }
                else -> {}
            }
        }
    }

    fun refresh() {
        viewModelScope.launch { refreshInternal() }
    }

    private suspend fun refreshInternal() {
        _loading.value = true
        val detection = codexBackend.detect()
        _detection.value = detection
        if (detection.installed) {
            codexBackend.ensureClient()
            refreshAccount()
        } else {
            _account.value = null
        }
        _loading.value = false
    }

    private suspend fun refreshAccount() {
        _account.value = parseAccount(codexBackend.accountRead())
    }

    fun login() {
        viewModelScope.launch {
            _busy.value = true
            codexBackend.ensureClient()
            val info = parseLogin(codexBackend.loginStart("chatgptDeviceCode"))
            if (info == null) {
                _message.value = context.getString(R.string.codex_login_login_failed)
            } else {
                _login.value = info
                _message.value = null
            }
            _busy.value = false
        }
    }

    fun cancelLogin() {
        val loginId = _login.value?.loginId
        viewModelScope.launch {
            _busy.value = true
            val ok = if (loginId != null) codexBackend.loginCancel(loginId) else true
            _login.value = null
            _message.value = context.getString(
                if (ok) R.string.codex_login_cancel_success else R.string.codex_login_cancel_failed
            )
            _busy.value = false
        }
    }

    fun logout() {
        viewModelScope.launch {
            _busy.value = true
            codexBackend.ensureClient()
            val ok = codexBackend.logout()
            if (ok) {
                _account.value = null
                _rateLimits.value = null
                _message.value = context.getString(R.string.codex_login_logout_success)
            } else {
                _message.value = context.getString(R.string.codex_login_logout_failed)
            }
            _busy.value = false
        }
    }

    fun refreshRateLimits() {
        viewModelScope.launch {
            _busy.value = true
            codexBackend.ensureClient()
            val raw = codexBackend.rateLimits()
            _rateLimits.value = parseRateLimits(raw)
            _message.value = context.getString(
                if (raw == null) R.string.codex_login_quota_failed else R.string.codex_login_quota_updated
            )
            _busy.value = false
        }
    }

    fun install() {
        viewModelScope.launch {
            _busy.value = true
            val detection = codexBackend.install()
            _detection.value = detection
            _message.value = if (detection.installed) {
                context.getString(R.string.codex_login_install_success)
            } else {
                context.getString(R.string.codex_login_install_failed, detection.error ?: "")
            }
            _busy.value = false
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun parseAccount(raw: JsonObject?): CodexAccountInfo? {
        val account = raw?.get("account") as? JsonObject ?: return null
        return CodexAccountInfo(
            email = account.str("email") ?: account.str("emailAddress"),
            planType = account.str("planType") ?: account.str("plan_type")
                ?: raw?.str("planType") ?: raw?.str("plan_type"),
            type = account.str("type") ?: account.str("accountType")
        )
    }

    private fun parseLogin(raw: JsonObject?): CodexLoginInfo? {
        if (raw == null) return null
        val root = (raw["login"] as? JsonObject) ?: raw
        val loginId = root.str("loginId") ?: root.str("login_id") ?: root.str("id")
        val authUrl = root.str("authUrl") ?: root.str("auth_url")
            ?: root.str("verificationUrl") ?: root.str("verification_url")
        val deviceCode = root.str("deviceCode") ?: root.str("device_code")
            ?: root.str("userCode") ?: root.str("user_code")
        if (loginId == null && authUrl == null && deviceCode == null) return null
        return CodexLoginInfo(loginId = loginId, authUrl = authUrl, deviceCode = deviceCode)
    }

    private fun parseRateLimits(raw: JsonObject?): CodexRateLimits? {
        if (raw == null) return null
        val root = (raw["rateLimits"] as? JsonObject)
            ?: (raw["rate_limits"] as? JsonObject)
            ?: raw
        val planType = root.str("planType") ?: root.str("plan_type")
        val windows = listOf("primary", "secondary").mapNotNull { key ->
            val window = root[key] as? JsonObject ?: return@mapNotNull null
            CodexRateWindow(
                key = key,
                usedPercent = window.int("usedPercent") ?: window.int("used_percent"),
                windowMinutes = window.int("windowDurationMins") ?: window.int("window_duration_mins"),
                resetsAt = window.long("resetsAt") ?: window.long("resets_at")
            )
        }
        val credits = (root["credits"] as? JsonObject)?.let { obj ->
            val unlimited = obj.bool("unlimited") ?: false
            if (unlimited) {
                context.getString(R.string.codex_login_unlimited)
            } else {
                obj.str("balance")?.let { context.getString(R.string.codex_login_credits_remaining, it) }
            }
        }
        if (planType == null && windows.isEmpty() && credits == null) return null
        return CodexRateLimits(planType = planType, windows = windows, credits = credits)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
}
