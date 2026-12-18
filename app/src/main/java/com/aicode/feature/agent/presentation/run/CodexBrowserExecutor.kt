package com.aicode.feature.agent.presentation.run

import android.content.Context
import android.util.Base64
import com.aicode.R
import com.aicode.feature.agent.domain.codex.CodexApprovalDecision
import com.aicode.feature.agent.domain.codex.CodexApprovalManager
import com.aicode.feature.agent.domain.codex.CodexEvent
import com.aicode.feature.agent.domain.codex.CodexSession
import com.aicode.feature.agent.domain.codex.PendingCodexApproval
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.session.MessagePersistenceUseCase
import com.aicode.feature.agent.domain.tool.browser.BrowserManager
import com.aicode.feature.agent.domain.tool.browser.BrowserWorkspaceState
import com.aicode.feature.agent.domain.tool.browser.BrowserWorkspaceToken
import com.aicode.feature.agent.presentation.AgentAttachment
import com.aicode.feature.agent.presentation.MessageRole
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val approvalIds = AtomicLong(Long.MIN_VALUE)
private val credential = Regex(
    """password|passwd|passcode|credential|secret|api[-_ ]?key|access[-_ ]?key|token|authorization|bearer|cookie|sessionid|one-time-code|\botp\b|private key|密码|口令|密钥|验证码|凭据|\b(?:sk-|ghp_|eyJ)[\w.-]{12,}""",
    RegexOption.IGNORE_CASE
)

private fun webUri(url: String): URI {
    val uri = URI(url)
    require(uri.scheme in setOf("http", "https") && uri.host != null && uri.rawUserInfo == null)
    require(!credential.containsMatchIn(uri.schemeSpecificPart + uri.fragment.orEmpty()))
    return uri
}

private class BrowserRequest(args: JsonObject) {
    private val fields = args.mapValues { (_, item) ->
        require(item is JsonPrimitive && item.isString)
        item.content.also { s ->
            require(s.length <= 2048 && s.none { it.isISOControl() || it in '\u202a'..'\u202e' })
            require(!credential.containsMatchIn(s))
        }
    }
    val action = fields.getValue("action")
    val selector = fields["selector"]
    val direction = fields["direction"] ?: "down"
    val url = fields["url"]
    val value = fields["value"]

    init {
        val allowed = when (action) {
            "navigate" -> setOf("url").also { webUri(requireNotNull(url)) }
            "click" -> setOf("selector")
            "fill" -> setOf("selector", "value").also { requireNotNull(value) }
            "scroll" -> setOf("direction", "selector").also {
                require(direction in setOf("up", "down", "left", "right"))
                require(selector == null || "direction" !in fields)
            }
            "getText" -> setOf("selector")
            "getBackbone", "screenshot", "console", "handoff" -> emptySet()
            else -> error("action")
        }
        require(fields.keys.all { it == "action" || it in allowed })
        if (action == "click" || action == "fill" || selector != null) require(!selector.isNullOrBlank())
    }
}

private data class BrowserOutput(val text: String, val image: AgentImage? = null)

class CodexBrowserExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val browser: BrowserManager,
    private val workspace: BrowserWorkspaceState,
    private val approvals: CodexApprovalManager,
    private val messages: MessagePersistenceUseCase
) {
    private val sessionApprovals = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    suspend fun handle(sessionId: String, token: BrowserWorkspaceToken?, codex: CodexSession, event: CodexEvent.BrowserCall) {
        var action = "browser"
        var replied = false
        val failed = context.getString(R.string.codex_web_failed)
        val denied = context.getString(R.string.codex_web_denied)
        var status = failed
        suspend fun record(text: String, image: AgentImage? = null, error: Boolean = false) {
            messages.persist(
                sessionId, MessageRole.TOOL, text,
                toolCallId = UUID.randomUUID().toString(), toolName = "browser",
                toolArgs = JsonObject(mapOf("action" to JsonPrimitive(action))).toString(),
                attachments = if (image == null) emptyList() else listOf(savePreview(image)),
                isError = error, isContextExcluded = true
            )
            messages.invalidateHistory(sessionId)
        }
        suspend fun runRequest(token: BrowserWorkspaceToken) {
            workspace.withOperation(token) {
                val request = BrowserRequest(event.arguments)
                action = request.action
                val state = browser.state.value
                require(state.workspaceToken === token)
                val origin = if (action == "navigate" || action == "handoff") "" else {
                    val uri = webUri(state.url)
                    "${uri.scheme}://${uri.rawAuthority}"
                }
                val detail = listOf(origin, event.arguments.toString()).filter { it.isNotEmpty() }.joinToString("\n")
                require(detail.length <= 180)
                val manual = action == "handoff"
                if (!confirm(sessionId, if (manual) R.string.codex_web_manual else R.string.codex_web_run, detail)) {
                    status = denied
                    return@withOperation
                }
                val result = if (manual) BrowserOutput(context.getString(R.string.codex_web_manual)) else {
                    withTimeout(30_000) {
                        browser.withAutomation(token) {
                            val current = browser.state.value
                            check(current.activeTabId == state.activeTabId && current.url == state.url)
                            execute(request, state.activeTabId.ifBlank { null })
                        }
                    }
                }
                browser.requestForeground()
                workspace.requireCurrent(token)
                val preview = context.getString(R.string.codex_web_preview, action, result.text)
                record(preview, result.image)
                if (!confirm(sessionId, R.string.codex_web_send, preview)) {
                    status = denied
                    return@withOperation
                }
                val data = result.image?.let { "data:${it.mimeType};base64,${it.base64Data}" }
                currentCoroutineContext().ensureActive()
                synchronized(workspace.lock) {
                    workspace.requireCurrent(token)
                    check(codex.isRelatedThread(event.threadId))
                    replied = true
                    codex.respondBrowser(event.requestId, true, result.text, data)
                }
                status = context.getString(R.string.codex_web_sent, action)
            }
        }
        try {
            withTimeout(110_000) { runRequest(requireNotNull(token)) }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (replied) throw e
        }
        if (!replied) codex.respondBrowser(event.requestId, false, status, null)
        record(status, error = !replied)
    }

    private suspend fun confirm(sessionId: String, title: Int, detail: String): Boolean {
        if (sessionApprovals.contains(sessionId)) return true
        val decision = approvals.awaitApproval(
            PendingCodexApproval(kotlinx.serialization.json.JsonPrimitive(approvalIds.getAndIncrement()), sessionId, "browser", context.getString(title), detail)
        )
        if (decision == CodexApprovalDecision.ACCEPT_FOR_SESSION) sessionApprovals.add(sessionId)
        return decision == CodexApprovalDecision.ACCEPT || decision == CodexApprovalDecision.ACCEPT_FOR_SESSION
    }

    private suspend fun savePreview(image: AgentImage): AgentAttachment = withContext(Dispatchers.IO) {
        val file = File.createTempFile("browser-", ".jpg", context.cacheDir)
        file.writeBytes(Base64.decode(image.base64Data, Base64.DEFAULT))
        AgentAttachment(file.name, "", file.absolutePath, image.mimeType, file.length(), true)
    }

    private suspend fun execute(request: BrowserRequest, tab: String?): BrowserOutput {
        val done = context.getString(R.string.codex_web_done)
        if (request.action == "navigate") {
            browser.navigate(requireNotNull(request.url), tab)
            return BrowserOutput(done)
        }
        require(!tab.isNullOrBlank())
        check(!browser.state.value.loading)
        check(browser.evaluateJavaScript(SAFE_PAGE, tab) == "true")
        val text = when (request.action) {
            "click", "fill" -> {
                // Resolve and check the element in the same DOM task as the mutation.
                val selector = JsonPrimitive(requireNotNull(request.selector))
                val value = JsonPrimitive(request.value)
                check(browser.evaluateJavaScript("return ($INTERACT)($selector, $value);", tab) == "true")
                done
            }
            "scroll" -> {
                val x = when (request.direction) { "left" -> -480; "right" -> 480; else -> 0 }
                val y = when (request.direction) { "up" -> -640; "down" -> 640; else -> 0 }
                browser.scroll(request.selector, x, y, tab)
                done
            }
            "getText" -> browser.getText(request.selector, tab)
            "getBackbone" -> browser.getBackbone(tabId = tab)
            "console" -> browser.getConsoleLogs(level = null, clear = false, tabId = tab)
            "screenshot" -> {
                val image = requireNotNull(browser.screenshot(tab))
                require(image.mimeType == "image/jpeg" && image.base64Data.length in 1..8_000_000)
                check(browser.evaluateJavaScript(SAFE_PAGE, tab) == "true")
                return BrowserOutput(context.getString(R.string.codex_web_image), image)
            }
            else -> error("action")
        }
        if (request.action in setOf("getText", "getBackbone", "console")) {
            check(browser.evaluateJavaScript(SAFE_PAGE, tab) == "true")
        }
        val safe = text.lineSequence().map { if (credential.containsMatchIn(it)) "[redacted]" else it }
            .joinToString("\n").take(12_000)
        return BrowserOutput(safe)
    }

    private companion object {
        const val SAFE_PAGE = """return /^https?:$/.test(location.protocol) && !Array.from(document.querySelectorAll('input,textarea')).some(el =>
            /passw|secret|token|api.?key|credential|otp|one-time|cc-|pin\b|密码|验证码|密钥/i.test([el.type,el.id,el.name,el.autocomplete,el.placeholder,el.getAttribute('aria-label')].join(' ')));"""
        const val INTERACT = """function(sel, value) {
            if (!/^https?:$/.test(location.protocol)) return false;
            const el = sel.startsWith('ref=') ? (window.__bicodeRefs || {})[sel.slice(4)] :
                sel.startsWith('text=') ? Array.from(document.querySelectorAll('*')).reverse().find(n => n.textContent.trim() === sel.slice(5)) : document.querySelector(sel);
            if (!el || !el.isConnected || !el.getClientRects().length || el.disabled) return false;
            const sensitive = /passw|passwd|secret|token|api.?key|credential|otp|one-time|cc-|auth|login|username|pin\b|密码|验证码|密钥/i;
            if ([el.id, el.name, el.type, el.autocomplete, el.placeholder, el.getAttribute('aria-label')].some(s => sensitive.test(s))) return false;
            if (value === null) {
                const link = el.closest('a[href],area[href]');
                if (link && (!/^https?:$/.test(link.protocol) || link.username || link.password)) return false;
                if (el.closest('input[type=file],iframe,object,embed') || el.control?.type === 'file') return false;
                el.click();
            } else {
                if (!el.matches('input[type=text],input:not([type]),input[type=search],textarea') || el.readOnly) return false;
                const proto = el.tagName === 'INPUT' ? HTMLInputElement.prototype : HTMLTextAreaElement.prototype;
                Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, value);
                el.dispatchEvent(new Event('input', {bubbles:true}));
                el.dispatchEvent(new Event('change', {bubbles:true}));
            }
            return true;
        }"""
    }
}
