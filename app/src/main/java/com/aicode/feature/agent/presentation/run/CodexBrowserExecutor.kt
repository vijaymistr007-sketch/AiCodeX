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
import com.aicode.feature.agent.domain.tool.browser.BrowserForeground
import com.aicode.feature.agent.domain.tool.browser.workspaceHtml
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
import kotlinx.coroutines.sync.withLock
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

internal data class BrowserGrant(
    val sessionId: String,
    val threadId: String,
    val token: BrowserWorkspaceToken,
    val origin: String,
    val action: String,
    val arguments: String
)

internal fun browserArgumentFingerprint(arguments: JsonObject): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256").digest(arguments.toString().encodeToByteArray())
    return java.util.Base64.getEncoder().encodeToString(digest)
}

internal class BrowserRequest(args: JsonObject) {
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
    val key = fields["key"]
    val tabId = fields["tabId"]
    val local = url?.takeUnless { it.startsWith("http://") || it.startsWith("https://") }?.let(::workspaceHtml)
    val exports = action in setOf("status", "listTabs", "getText", "getBackbone", "console", "screenshot")
    init {
        val allowed = when (action) {
            "navigate", "newTab" -> setOf("url").also {
                if (local == null) webUri(requireNotNull(url)) else require(!credential.containsMatchIn(local))
            }
            "selectTab", "closeTab" -> setOf("tabId").also { require(!tabId.isNullOrBlank()) }
            "press" -> setOf("key").also { require(key in setOf("Enter", "Escape", "Tab", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight", " ")) }
            "reload", "back", "listTabs", "status" -> emptySet()
            "click" -> setOf("selector")
            "fill", "select" -> setOf("selector", "value").also { requireNotNull(value) }
            "scroll" -> setOf("direction", "selector").also {
                require(direction in setOf("up", "down", "left", "right"))
                require(selector == null || "direction" !in fields)
            }
            "getText" -> setOf("selector")
            "getBackbone", "screenshot", "console", "handoff" -> emptySet()
            else -> error("action")
        }
        require(fields.keys.all { it == "action" || it in allowed })
        if (action in setOf("click", "fill", "select") || selector != null) require(!selector.isNullOrBlank())
    }
}

internal fun BrowserRequest.requiresExportConfirmation(autoApprove: Boolean, localPage: Boolean) =
    exports && (!autoApprove || (!localPage && action != "listTabs"))

internal fun isLoopbackBrowserUrl(url: String): Boolean {
    val host = runCatching { URI(url).host }.getOrNull()
        ?.removePrefix("[")?.removeSuffix("]") ?: return false
    return host.equals("localhost", ignoreCase = true) || host == "127.0.0.1" || host == "::1"
}

private data class BrowserOutput(val text: String, val image: AgentImage? = null)

class CodexBrowserExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val browser: BrowserManager,
    private val workspace: BrowserWorkspaceState,
    private val approvals: CodexApprovalManager,
    private val messages: MessagePersistenceUseCase
) {
    private val grants = java.util.concurrent.ConcurrentHashMap.newKeySet<BrowserGrant>()

    suspend fun handle(
        sessionId: String, token: BrowserWorkspaceToken?, codex: CodexSession,
        event: CodexEvent.BrowserCall, autoApprove: Boolean = false
    ) {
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
            workspace.modelCalls.withLock {
                workspace.requireCurrent(token)
                val request = BrowserRequest(event.arguments)
                action = request.action
                val state = browser.state.value
                require(state.workspaceToken === token)
                check(codex.ownsTurn(event.threadId, event.turnId) && workspace.handoff.value == null)
                val targetTab = request.tabId?.let { id -> state.tabs.single { it.id == id } }
                val url = request.url ?: targetTab?.url ?: state.url
                val id = targetTab?.id ?: state.activeTabId
                val local = request.local ?: withContext(Dispatchers.Main) { browser.previewPath(id, url) }
                if (local != null) {
                    require(!credential.containsMatchIn(local))
                    browser.validateHtml(local, token)
                    if (request.url == null) webUri(url)
                }
                val origin = when {
                    local != null -> local
                    action == "listTabs" -> "tabs"
                    url.isEmpty() && action in setOf("selectTab", "closeTab") -> "blank"
                    else -> webUri(url).let { "${it.scheme}://${it.rawAuthority}" }
                }
                val detail = "$origin\n${event.arguments}"
                require(detail.length <= 4096)
                grants.removeAll { it.token !== token }
                val grant = if (request.exports && action != "listTabs") {
                    val scope = if (local == null) origin else "$origin@${webUri(url).rawAuthority}"
                    BrowserGrant(sessionId, event.threadId, token, scope, action, browserArgumentFingerprint(event.arguments))
                } else null
                val manual = action == "handoff"
                if (manual && local != null) {
                    status = "本地文件可直接在聊天里查看，请继续后台检查并返回文件链接。"
                    return@withLock
                }
                if (!manual && !autoApprove && !confirm(sessionId, R.string.codex_web_run, detail, grant)) {
                    status = denied
                    return@withLock
                }
                workspace.requireCurrent(token)
                check(codex.ownsTurn(event.threadId, event.turnId) && browser.state.value.tabs == state.tabs && browser.state.value.activeTabId == state.activeTabId)
                val result = if (manual) {
                    require(state.activeTabId.isNotBlank())
                    val handoff = workspace.beginHandoff(BrowserForeground(sessionId, token, state.activeTabId))
                    try {
                        if (!withTimeout(300_000L) { handoff.completed.await() }) {
                            status = denied
                            return@withLock
                        }
                        BrowserOutput(context.getString(R.string.codex_web_done))
                    } finally {
                        workspace.completeHandoff(handoff.id, false)
                    }
                } else {
                    withTimeout(30_000) {
                        browser.withAutomation(token) {
                            val current = browser.state.value
                            check(current.activeTabId == state.activeTabId && current.url == state.url)
                            check(current.tabs == state.tabs && workspace.handoff.value == null)
                            execute(request, state.activeTabId.ifBlank { null }, token)
                        }
                    }
                }
                workspace.requireCurrent(token)
                if (request.requiresExportConfirmation(autoApprove, local != null || isLoopbackBrowserUrl(url))) {
                    val preview = context.getString(R.string.codex_web_preview, action, result.text)
                    record(preview, result.image)
                    if (!confirm(sessionId, R.string.codex_web_send, "$origin\n$preview")) {
                        status = denied
                        return@withLock
                    }
                }
                val data = result.image?.let { "data:${it.mimeType};base64,${it.base64Data}" }
                currentCoroutineContext().ensureActive()
                synchronized(workspace.lock) {
                    workspace.requireCurrent(token)
                    check(codex.ownsTurn(event.threadId, event.turnId))
                    replied = true
                    codex.respondBrowser(event.requestId, true, result.text, data)
                }
                status = context.getString(R.string.codex_web_sent, action)
            }
        }
        try {
            withTimeout(560_000L) {
                workspace.withOperation(token) {
                    runRequest(requireNotNull(token))
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (replied) throw e
        }
        if (!replied) codex.respondBrowser(event.requestId, false, status, null)
        record(status, error = !replied)
    }

    private suspend fun confirm(sessionId: String, title: Int, detail: String, grant: BrowserGrant? = null): Boolean {
        if (grant != null && grant in grants) return true
        val choices = CodexApprovalDecision.entries.toSet()
        val decision = approvals.awaitApproval(
            PendingCodexApproval(JsonPrimitive(approvalIds.getAndIncrement()), sessionId, "browser", context.getString(title), detail,
                decisions = if (grant == null) choices - CodexApprovalDecision.ACCEPT_FOR_SESSION else choices)
        )
        if (grant != null && decision == CodexApprovalDecision.ACCEPT_FOR_SESSION) {
            grants.add(grant)
            return true
        }
        return decision == CodexApprovalDecision.ACCEPT
    }

    private suspend fun savePreview(image: AgentImage): AgentAttachment = withContext(Dispatchers.IO) {
        val file = File.createTempFile("browser-", ".jpg", context.cacheDir)
        file.writeBytes(Base64.decode(image.base64Data, Base64.DEFAULT))
        AgentAttachment(file.name, "", file.absolutePath, image.mimeType, file.length(), true)
    }

    private suspend fun execute(request: BrowserRequest, tab: String?, token: BrowserWorkspaceToken): BrowserOutput {
        val done = context.getString(R.string.codex_web_done)
        when (request.action) {
            "navigate", "newTab" -> {
                suspend fun load(id: String) {
                    if (request.local != null) browser.openHtml(request.local, token, id)
                    else browser.navigate(requireNotNull(request.url), id)
                }
                if (request.action == "newTab" || tab == null) browser.openNewTab(token, ::load)
                else load(tab)
                return BrowserOutput(done)
            }
            "selectTab", "closeTab" -> {
                val id = requireNotNull(request.tabId)
                check(if (request.action == "selectTab") browser.selectTab(id) else browser.closeTab(id))
                return BrowserOutput(done)
            }
            "listTabs" -> return BrowserOutput(browser.listTabs().joinToString("\n") { if (it.id == tab) "* ${it.id}" else it.id })
        }
        require(!tab.isNullOrBlank())
        val url = browser.state.value.url
        suspend fun safePage() {
            browser.checkDocument(tab, url)
            check(browser.evaluateJavaScript("if (location.href !== ${JsonPrimitive(url)}) return false; $SAFE_PAGE", tab) == "true")
            browser.checkDocument(tab, url)
        }
        safePage()
        val text = when (request.action) {
            "status" -> "$tab · ${browser.state.value.title}\n${browser.getViewportInfo(tab)}"
            "reload" -> { browser.reload(tab); done }
            "back" -> { check(browser.canGoBackWithinOrigin(tab)); check(browser.goBack(tab)); done }
            "press" -> { check(browser.pressKey(requireNotNull(request.key), tab)); done }
            "click", "fill", "select" -> {
                // Resolve and check the element in the same DOM task as the mutation.
                val selector = JsonPrimitive(requireNotNull(request.selector))
                val value = JsonPrimitive(request.value)
                check(browser.evaluateJavaScript("if (location.href !== ${JsonPrimitive(url)}) return false; return ($INTERACT)($selector, $value, ${request.action == "select"});", tab) == "true")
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
                safePage()
                return BrowserOutput(context.getString(R.string.codex_web_image), image)
            }
            else -> error("action")
        }
        if (request.exports) safePage()
        val safe = text.lineSequence().map { if (credential.containsMatchIn(it)) "[redacted]" else it }
            .joinToString("\n").take(12_000)
        return BrowserOutput(safe)
    }

    private companion object {
        const val SAFE_PAGE = """return /^https?:$/.test(location.protocol) && !Array.from(document.querySelectorAll('input,textarea,select,[contenteditable=true]')).some(el =>
            /passw|secret|token|api.?key|credential|otp|one-time|cc-|pin\b|密码|验证码|密钥/i.test([el.type,el.id,el.name,el.autocomplete,el.placeholder,el.getAttribute('aria-label')].join(' ')));"""
        const val INTERACT = """function(sel, value, select) {
            if (!/^https?:$/.test(location.protocol)) return false;
            const el = sel.startsWith('ref=') ? (window.__bicodeRefs || {})[sel.slice(4)] :
                sel.startsWith('text=') ? Array.from(document.querySelectorAll('*')).reverse().find(n => n.textContent.trim() === sel.slice(5)) : document.querySelector(sel);
            if (!el || !el.isConnected || !el.getClientRects().length || el.disabled) return false;
            const sensitive = /passw|passwd|secret|token|api.?key|credential|otp|one-time|cc-|auth|login|username|pin\b|密码|验证码|密钥/i;
            if ([el.id, el.name, el.type, el.autocomplete, el.placeholder, el.getAttribute('aria-label')].some(s => sensitive.test(s))) return false;
            if (select) {
                if (!el.matches('select')) return false;
                const option = Array.from(el.options).find(o => !o.disabled && (o.value === value || o.text === value));
                if (!option) return false;
                el.selectedIndex = option.index;
                el.dispatchEvent(new Event('input', {bubbles:true}));
                el.dispatchEvent(new Event('change', {bubbles:true}));
            } else if (value === null) {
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
