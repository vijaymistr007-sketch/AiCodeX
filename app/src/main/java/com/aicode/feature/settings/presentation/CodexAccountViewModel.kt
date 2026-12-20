package com.aicode.feature.settings.presentation

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.R
import com.aicode.feature.agent.domain.codex.CodexBackend
import com.aicode.feature.agent.domain.codex.CodexEvent
import com.aicode.feature.agent.domain.codex.CodexProviderStore
import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.serialization.json.contentOrNull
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
    providerStore: CodexProviderStore,
    private val engine: LinuxContainerEngine,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    private val codexBackend = CodexBackend(engine, providerStore = providerStore)

    override fun onCleared() {
        codexBackend.close()
    }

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

    private val _doctor = MutableStateFlow(DoctorState())
    internal val doctor = _doctor.asStateFlow()

    internal fun runDoctor() {
        if (_doctor.value.running) return
        _doctor.value = DoctorState(running = true)
        viewModelScope.launch {
            _doctor.value = try {
                DoctorState(summary = diagnoseCodex(engine))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                DoctorState(summary = "检测未完成，请重试")
            }
        }
    }

    enum class Probe { IDLE, CHECKING, FAILED, INVALID_ACCOUNT, VERIFIED }

    private val _probe = MutableStateFlow(Probe.IDLE)
    val probe = _probe.asStateFlow()
    private var observer: Job? = null
    private var revision = 0L

    init {
        refresh()
    }

    private suspend fun connect() {
        observer?.cancel()
        try {
            check(codexBackend.ensureClient())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateAccount(null, Probe.FAILED)
            throw e
        }
        observer = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { collectEvents() }
    }

    private fun runAction(failure: Int, refreshing: Boolean = false, action: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        _loading.value = refreshing
        _message.value = null
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _message.value = context.getString(failure)
            } finally {
                _loading.value = false
                _busy.value = false
            }
        }
    }

    private suspend fun collectEvents() {
        codexBackend.events().collect { event ->
            when (event) {
                is CodexEvent.LoginCompleted -> {
                    val pending = _login.value ?: return@collect
                    if (event.loginId != null && event.loginId != pending.loginId) return@collect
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
                is CodexEvent.RateLimitsUpdated -> {
                    if (_account.value != null) parseRateLimits(event.params)?.let { _rateLimits.value = it }
                }
                is CodexEvent.AccountUpdated -> {
                    if (event.account == null) refreshAccount() else updateAccount(parseAccount(event.account))
                }
                else -> {}
            }
        }
    }

    fun refresh() {
        runAction(R.string.codex_account_read_failed, refreshing = true) { refreshInternal() }
    }

    private suspend fun refreshInternal(install: Boolean = false) {
        observer?.cancel()
        updateAccount(null, Probe.CHECKING)
        _detection.value = null
        val detection = if (install) codexBackend.install() else codexBackend.detect()
        _detection.value = detection
        if (install) _message.value = context.getString(
            if (detection.installed) R.string.codex_builtin_success else R.string.codex_builtin_error
        )
        if (detection.installed) {
            connect()
            refreshAccount()
        } else {
            _probe.value = Probe.FAILED
            _login.value = null
        }
    }

    private suspend fun refreshAccount() {
        val request = ++revision
        val raw = try {
            codexBackend.accountRead()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (request != revision) return
        val value = raw?.get("account")
        if (value !== kotlinx.serialization.json.JsonNull &&
            (value !is JsonObject || value.isEmpty())
        ) {
            updateAccount(null, if (raw == null) Probe.FAILED else Probe.INVALID_ACCOUNT)
            _message.value = context.getString(R.string.codex_account_read_failed)
            return
        }
        updateAccount(parseAccount(value as? JsonObject, raw))
    }

    private fun updateAccount(account: CodexAccountInfo?, result: Probe = Probe.VERIFIED) {
        revision++
        _probe.value = result
        if (_account.value != account) _rateLimits.value = null
        _account.value = account
        if (account != null) _login.value = null
    }

    fun login() {
        if (_probe.value != Probe.VERIFIED || _login.value != null || _account.value != null) return
        runAction(R.string.codex_login_login_failed) {
            connect()
            val info = parseLogin(codexBackend.loginStart("chatgptDeviceCode"))
            if (info == null) {
                _message.value = context.getString(R.string.codex_login_login_failed)
            } else {
                _login.value = info
                _message.value = null
            }
        }
    }

    fun cancelLogin() {
        val pending = _login.value ?: return
        val loginId = pending.loginId
        runAction(R.string.codex_login_cancel_failed) {
            val ok = if (loginId != null) codexBackend.loginCancel(loginId) else true
            if (_login.value != pending) return@runAction
            if (ok) _login.value = null
            _message.value = context.getString(
                if (ok) R.string.codex_login_cancel_success else R.string.codex_login_cancel_failed
            )
        }
    }

    fun logout() {
        runAction(R.string.codex_login_logout_failed) {
            connect()
            val ok = codexBackend.logout()
            if (ok) {
                updateAccount(null)
                _message.value = context.getString(R.string.codex_login_logout_success)
            } else {
                _message.value = context.getString(R.string.codex_login_logout_failed)
            }
        }
    }

    fun refreshRateLimits() {
        runAction(R.string.codex_login_quota_failed) {
            val account = _account.value ?: return@runAction
            connect()
            val raw = codexBackend.rateLimits()
            if (_account.value != account) return@runAction
            val limits = parseRateLimits(raw)
            if (limits != null) _rateLimits.value = limits
            _message.value = context.getString(
                if (limits == null) R.string.codex_login_quota_failed else R.string.codex_login_quota_updated
            )
        }
    }

    fun install() {
        runAction(R.string.codex_builtin_error, refreshing = true) {
            refreshInternal(install = true)
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun parseAccount(account: JsonObject?, envelope: JsonObject? = null): CodexAccountInfo? {
        account ?: return null
        return CodexAccountInfo(
            email = account.str("email") ?: account.str("emailAddress"),
            planType = account.str("planType") ?: account.str("plan_type")
                ?: envelope?.str("planType") ?: envelope?.str("plan_type"),
            type = account.str("type") ?: account.str("accountType")
        )
    }

    internal companion object {
        fun parseLogin(raw: JsonObject?): CodexLoginInfo? {
            fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)
                ?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            if (raw == null) return null
            val root = (raw["login"] as? JsonObject) ?: raw
            val loginId = root.str("loginId") ?: root.str("login_id") ?: root.str("id") ?: return null
            val authUrl = root.str("authUrl") ?: root.str("auth_url")
                ?: root.str("verificationUrl") ?: root.str("verification_url") ?: return null
            val deviceCode = root.str("userCode") ?: root.str("user_code")
                ?: root.str("deviceCode") ?: root.str("device_code") ?: return null
            return CodexLoginInfo(loginId, authUrl, deviceCode)
        }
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
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
}
