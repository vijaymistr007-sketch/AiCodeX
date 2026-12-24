package com.aicode.feature.agent.domain.codex

import android.content.Context
import android.util.AtomicFile
import com.aicode.core.security.KeystoreCipher
import com.google.gson.Gson
import com.google.gson.JsonPrimitive
import com.google.gson.annotations.SerializedName
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.URI
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val ENV_KEY = "AICODE_CODEX_API_KEY"

internal fun needsCodexMetadataFilter(baseUrl: String): Boolean {
    val uri = URI(baseUrl)
    val host = requireNotNull(uri.host).lowercase().removeSuffix(".")
    return !(uri.scheme.equals("https", true) && uri.rawUserInfo == null &&
        uri.port in setOf(-1, 443) && (host == "api.openai.com" ||
        (host in setOf("chatgpt.com", "chat.openai.com") &&
            uri.normalize().path.trimEnd('/') == "/backend-api/codex")))
}

data class CodexKeyInfo(val id: String, val label: String, val active: Boolean)

internal fun codexClientHeaders(headers: Map<String, String>, version: String?): Map<String, String> {
    val result = headers.toMutableMap()
    val versionNumber = version?.removePrefix("codex-cli ").orEmpty().ifBlank { "0.0.0" }
    mapOf("originator" to "codex_cli_rs", "User-Agent" to "codex_cli_rs/$versionNumber").forEach { (name, value) ->
        if (result.keys.none { it.equals(name, ignoreCase = true) }) result[name] = value
    }
    return result
}

data class CodexProvider(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("baseUrl") val baseUrl: String,
    @SerializedName("model") val model: String,
    @Transient val keys: List<CodexKeyInfo> = emptyList(),
    @SerializedName("streamIdleSeconds") val streamIdleSeconds: Int? = null,
    @SerializedName("profiles") val profiles: Map<String, CodexModelProfile>? = null,
    @SerializedName("modelIds") val modelIds: List<String>? = null,
    @SerializedName("officialClient") val officialClient: Boolean = false
)

internal fun CodexProvider.availableModelIds() = buildList {
    if (modelIds != null) addAll(modelIds) else addAll(profiles.orEmpty().keys)
    add(model)
}.filter { it.isNotBlank() }.distinct()

class CodexLaunchConfig(
    val args: List<String>,
    val env: Map<String, String>,
    val model: String,
    val revision: String,
    val profiles: Map<String, CodexModelProfile> = emptyMap()
)

/**
 * 自定义 Codex 供应商：保存 baseUrl / 模型 / 多把 API Key，启动 `codex app-server` 时
 * 通过 `-c model_providers.<id>.*` 参数与 `AICODE_CODEX_API_KEY` 环境变量注入。
 * 数据加密存放在 noBackupFilesDir/codex_providers.enc。
 */
@Singleton
class CodexProviderStore internal constructor(
    private val read: () -> ByteArray?,
    private val write: (ByteArray) -> Unit
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        read = { readEncrypted(context) },
        write = { bytes -> writeEncrypted(context, bytes) }
    )

    private class Key(
        @SerializedName("value") val value: String,
        @SerializedName("id") val id: String = UUID.randomUUID().toString()
    )

    private class Entry(
        @SerializedName("provider") val provider: CodexProvider,
        @SerializedName("keys") val keys: List<Key>,
        @SerializedName("keyId") val keyId: String,
        @SerializedName("revision") val revision: String = UUID.randomUUID().toString(),
        @SerializedName("apiKey") val legacyKey: String? = null,
        @SerializedName("headers") val headers: Map<String, String>? = null
    ) {
        fun current() = keys.single { it.id == keyId }

        fun withKeys(keys: List<Key>, keyId: String) = Entry(provider, keys, keyId, headers = headers)
    }

    private data class Snapshot(
        @SerializedName("entries") val entries: List<Entry> = emptyList(),
        @SerializedName("activeId") val activeId: String? = null
    )

    private val mutex = Mutex()
    private val currentProviders = MutableStateFlow<List<CodexProvider>>(emptyList())
    private val currentId = MutableStateFlow<String?>(null)
    val providers: StateFlow<List<CodexProvider>> = currentProviders.asStateFlow()
    val activeId: StateFlow<String?> = currentId.asStateFlow()

    private val gson = Gson()

    private fun load(): Snapshot {
        val bytes = read() ?: return Snapshot()
        val state = checkNotNull(gson.fromJson(bytes.decodeToString(), Snapshot::class.java))
        return state.copy(entries = state.entries.map { entry ->
            val legacy = entry.legacyKey ?: return@map entry
            val key = Key(legacy, entry.provider.id)
            Entry(entry.provider, listOf(key), key.id, entry.revision, headers = entry.headers)
        })
    }

    private fun publish(state: Snapshot) {
        currentProviders.value = state.entries.map { entry ->
            entry.provider.copy(keys = entry.keys.mapIndexed { index, key ->
                val suffix = if (key.value.length > 8) key.value.takeLast(4) else ""
                CodexKeyInfo(key.id, "${index + 1}. ****$suffix", key.id == entry.keyId)
            })
        }
        currentId.value = state.activeId
    }

    init {
        runCatching { publish(load()) }
    }

    private suspend fun update(change: (Snapshot) -> Snapshot) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = load()
            val next = change(state)
            if (next === state) return@withLock
            write(gson.toJson(next).encodeToByteArray())
            publish(next)
        }
    }

    suspend fun save(
        id: String?,
        name: String,
        baseUrl: String,
        model: String,
        apiKey: String,
        streamIdleSeconds: Int? = null,
        headers: Map<String, String>? = null,
        profiles: Map<String, CodexModelProfile>? = null,
        modelIds: List<String>? = null,
        officialClient: Boolean = false
    ) = update { state ->
        val old = id?.let { target ->
            requireNotNull(state.entries.find { it.provider.id == target }) { "供应商不存在" }
        }
        val url = validateUrl(baseUrl)
        val label = name.trim()
        require(label.isNotEmpty() && label.none { it.isISOControl() }) { "请输入有效的供应商名称" }
        val modelId = model.trim()
        require(MODEL.matches(modelId)) { "请输入有效的模型 ID" }
        val values = parseKeys(apiKey)
        require(streamIdleSeconds == null || streamIdleSeconds > 0)
        val modelProfiles = profiles?.toMap() ?: old?.provider?.profiles
        modelProfiles?.forEach { (key, profile) ->
            require(MODEL.matches(key)) { "请输入有效的模型 ID" }
            profile.contextWindow?.let { require(it > 0) { "上下文窗口必须为正数" } }
        }
        val availableModels = modelIds?.map { it.trim() } ?: buildList {
            old?.provider?.let { existing ->
                addAll(existing.availableModelIds())
            }
            addAll(modelProfiles.orEmpty().keys)
            add(modelId)
        }.distinct()
        require(availableModels.isNotEmpty() && availableModels.all { MODEL.matches(it) }) {
            "请添加有效的模型 ID"
        }
        require(availableModels.distinct().size == availableModels.size) { "模型 ID 不能重复" }
        require(modelId in availableModels) { "默认模型必须属于已添加模型" }
        val provider = CodexProvider(
            id ?: "custom_${UUID.randomUUID()}", label, url, modelId,
            streamIdleSeconds = streamIdleSeconds, profiles = modelProfiles, modelIds = availableModels,
            officialClient = officialClient
        )
        val stored = old?.takeIf { it.provider.baseUrl == url }
        val resolved = validateHeaders(headers ?: stored?.headers.orEmpty())
        val entry = when {
            stored == null -> {
                require(values.isNotEmpty()) { if (old == null) "请输入 API Key" else "修改地址后请重新输入 API Key" }
                val keys = values.map { Key(it) }
                Entry(provider, keys, keys.first().id, headers = resolved)
            }
            values.isEmpty() -> Entry(provider, stored.keys, stored.keyId, headers = resolved)
            else -> {
                require(values.size == 1) { "请使用导入功能添加多把 API Key" }
                val value = values.single()
                require(stored.keys.none { it.id != stored.keyId && it.value == value }) { "API Key 已存在" }
                val keys = stored.keys.map { if (it.id == stored.keyId) Key(value, it.id) else it }
                Entry(provider, keys, stored.keyId, headers = resolved)
            }
        }
        val entries = if (old == null) state.entries + entry else state.entries.map { if (it === old) entry else it }
        Snapshot(entries, provider.id)
    }

    suspend fun requestCredentials(
        id: String?,
        baseUrl: String,
        apiKey: String,
        headers: Map<String, String>?
    ): Pair<String, Map<String, String>> = withContext(Dispatchers.IO) {
        val url = validateUrl(baseUrl)
        val stored = id?.let {
            mutex.withLock { load().entries.find { it.provider.id == id && it.provider.baseUrl == url } }
        }
        val key = if (apiKey.isBlank()) stored?.current()?.value else parseKeys(apiKey).firstOrNull()
        requireNotNull(key) { "请输入 API Key" }
        key to validateHeaders(headers ?: stored?.headers.orEmpty())
    }

    suspend fun headerNames(id: String): List<String> = withContext(Dispatchers.IO) {
        mutex.withLock { load().entries.find { it.provider.id == id }?.headers.orEmpty().keys.toList() }
    }

    private fun validateHeaders(headers: Map<String, String>): Map<String, String> {
        val names = mutableSetOf<String>()
        return headers.toMap().also { copy ->
            copy.forEach { (name, value) ->
                val lower = name.lowercase()
                require(HEADER_NAME.matches(name) && lower !in RESERVED_HEADERS && names.add(lower)) {
                    "Invalid or duplicate HTTP header name"
                }
                require(value.isNotBlank() && value.all { it in ' '..'~' }) { "Invalid HTTP header value" }
            }
        }
    }

    private fun parseKeys(text: String) = text.lines().map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith('#') }.distinct().also { values ->
            require(values.none { value -> value.any { it.isISOControl() } }) { "API Key 含非法字符" }
        }

    private suspend fun editKeys(providerId: String, change: (Entry) -> Entry) = update { state ->
        val old = requireNotNull(state.entries.find { it.provider.id == providerId }) { "供应商不存在" }
        val next = change(old)
        if (next === old) state else state.copy(entries = state.entries.map { if (it === old) next else it })
    }

    suspend fun importKeys(providerId: String, text: String): Int {
        var count = 0
        editKeys(providerId) { entry ->
            val existing = entry.keys.map { it.value }.toSet()
            val added = parseKeys(text).filterNot { it in existing }.map { Key(it) }
            count = added.size
            if (added.isEmpty()) entry else entry.withKeys(entry.keys + added, entry.keyId)
        }
        return count
    }

    suspend fun selectKey(providerId: String, keyId: String) = editKeys(providerId) { entry ->
        require(entry.keys.any { it.id == keyId }) { "API Key 不存在" }
        if (entry.keyId == keyId) entry else entry.withKeys(entry.keys, keyId)
    }

    suspend fun deleteKey(providerId: String, keyId: String) = editKeys(providerId) { entry ->
        val index = entry.keys.indexOfFirst { it.id == keyId }
        require(index >= 0) { "API Key 不存在" }
        require(entry.keys.size > 1) { "不能删除最后一把 API Key" }
        val keys = entry.keys.toMutableList().apply { removeAt(index) }
        val active = if (entry.keyId == keyId) keys[index % keys.size].id else entry.keyId
        entry.withKeys(keys, active)
    }

    suspend fun select(id: String?) = update { state ->
        require(id == null || state.entries.any { it.provider.id == id }) { "供应商不存在" }
        state.copy(activeId = id)
    }

    suspend fun delete(id: String) = update { state ->
        Snapshot(state.entries.filterNot { it.provider.id == id }, state.activeId?.takeUnless { it == id })
    }

    suspend fun launchConfig(
        providerOverride: Pair<Boolean, String?> = false to null,
        modelOverride: String? = null,
        codexVersion: String? = null
    ): CodexLaunchConfig? = withContext(Dispatchers.IO) {
        val (explicit, requested) = providerOverride
        if (explicit && requested == null) return@withContext null
        mutex.withLock {
            val state = load()
            val id = (if (explicit) requested else state.activeId) ?: return@withLock null
            val entry = requireNotNull(state.entries.singleOrNull { it.provider.id == id }) {
                "供应商不存在"
            }
            val provider = entry.provider
            val prefix = "model_providers.$id"
            val env = mutableMapOf(ENV_KEY to entry.current().value)
            if (needsCodexMetadataFilter(provider.baseUrl)) {
                env["AICODE_CODEX_FILTER_BASE"] = provider.baseUrl
            }
            val providerHeaders = if (provider.officialClient) {
                codexClientHeaders(entry.headers.orEmpty(), codexVersion)
            } else entry.headers.orEmpty()
            val mappings = validateHeaders(providerHeaders).entries.mapIndexed { index, (name, value) ->
                val variable = "AICODE_CODEX_HEADER_$index"
                env[variable] = value
                "\"$name\"=\"$variable\""
            }
            val headerArgs = if (mappings.isEmpty()) emptyList() else listOf(
                "-c", "$prefix.env_http_headers={${mappings.joinToString(", ")}}"
            )
            val selectedModel = modelOverride?.takeIf { it.isNotBlank() } ?: provider.model
            val contextArgs = provider.profiles?.get(selectedModel)?.contextWindow?.let { window ->
                listOf("-c", "model_context_window=$window")
            }.orEmpty()
            CodexLaunchConfig(
                args = listOf(
                    "-c", "model_provider=\"$id\"",
                    "-c", "$prefix.name=${JsonPrimitive(provider.name)}",
                    "-c", "$prefix.base_url=${JsonPrimitive(provider.baseUrl)}",
                    "-c", "$prefix.wire_api=\"responses\"",
                    "-c", "$prefix.env_key=\"$ENV_KEY\""
                ) + headerArgs + contextArgs + provider.streamIdleSeconds?.let { seconds ->
                    listOf("-c", "$prefix.stream_idle_timeout_ms=${seconds * 1000L}")
                }.orEmpty(),
                env = env,
                model = provider.model,
                revision = entry.revision,
                profiles = provider.profiles.orEmpty()
            )
        }
    }

    private fun validateUrl(input: String): String {
        val url = input.trim()
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host?.lowercase()
        require(uri != null && host != null && uri.rawUserInfo == null && uri.rawQuery == null &&
            uri.rawFragment == null && (uri.port == -1 || uri.port in 1..65535) && !uri.rawAuthority.endsWith(':')
        ) { "请输入有效的 API 地址" }
        val loopback = host == "localhost" || host == "[::1]" || host == "[0:0:0:0:0:0:0:1]" ||
            (host.startsWith("127.") && host.split('.').let { parts ->
                parts.size == 4 && parts.all { it.toIntOrNull()?.toString() == it && it.toInt() in 0..255 }
            })
        require(uri.scheme.equals("https", true) || (loopback && uri.scheme.equals("http", true))) {
            "仅回环地址允许 HTTP，其他地址请使用 HTTPS"
        }
        return url.trimEnd('/')
    }

    private companion object {
        const val FILE_NAME = "codex_providers.enc"
        val HEADER_NAME = Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]+")
        val RESERVED_HEADERS = setOf(
            "authorization", "proxy-authorization", "host", "content-length", "transfer-encoding",
            "connection", "proxy-connection", "keep-alive", "te", "trailer", "upgrade", "expect"
        )
        val MODEL = Regex("[A-Za-z0-9][A-Za-z0-9._:/+-]*")

        fun readEncrypted(context: Context): ByteArray? {
            val file = AtomicFile(File(context.noBackupFilesDir, FILE_NAME))
            if (!file.baseFile.exists()) return null
            val raw = runCatching { file.readFully() }.getOrNull() ?: return null
            return runCatching { KeystoreCipher.decryptBytes(raw) }.getOrElse { raw }
        }

        fun writeEncrypted(context: Context, bytes: ByteArray) {
            val file = AtomicFile(File(context.noBackupFilesDir, FILE_NAME))
            val out = file.startWrite()
            try {
                out.write(KeystoreCipher.encryptBytes(bytes))
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }
    }
}
