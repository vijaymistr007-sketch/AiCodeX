package com.aicode.feature.agent.domain.container

import android.content.res.AssetManager
import android.os.Build
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream

data class CodexCliRelease(val version: String, val notes: String, val available: Boolean)

private const val BUNDLED = "0.179.0" // scripts/prepare-codex.py
private const val MAX_BINARY = 512L * 1024 * 1024
private const val HOST = "codex-code-mode-host"
private val shaPattern = Regex("[a-fA-F0-9]{64}")
private val stable = Regex("""(?:0|[1-9]\d{0,8})(?:\.(?:0|[1-9]\d{0,8})){2}""")
private val mutex = Mutex()
private val deviceAbi get() = Build.SUPPORTED_64_BIT_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
    ?: error("Unsupported Codex ABI")

private fun newer(version: String, current: String): Boolean =
    version.split('.').zip(current.split('.')).firstOrNull { it.first != it.second }
        ?.let { (a, b) -> a.toInt() > b.toInt() } ?: false

internal data class CodexPackage(
    val version: String, val notes: String, val member: String, val url: String, val size: Long, val digest: String,
) {
    fun release(current: String) = CodexCliRelease(version, notes, newer(version, current))

    companion object {
        fun parse(text: String, abi: String, host: Boolean = false): CodexPackage {
            val json = Json.parseToJsonElement(text).jsonObject
            require(json["draft"] == JsonPrimitive(false) && json["prerelease"] == JsonPrimitive(false))
            val tag = json.getValue("tag_name").jsonPrimitive.content
            val version = tag.removePrefix("rust-v")
            require(tag.startsWith("rust-v") && stable.matches(version))
            val arch = when (abi) {
                "arm64-v8a" -> "aarch64"
                "x86_64" -> "x86_64"
                else -> error("Unsupported Codex ABI")
            }
            val program = if (host) HOST else "codex"
            val member = "$program-$arch-unknown-linux-musl"
            val name = "$member.tar.gz"
            val asset = json.getValue("assets").jsonArray.map { it.jsonObject }.single {
                it["name"] == JsonPrimitive(name)
            }
            val url = "https://github.com/openai/codex/releases/download/$tag/$name"
            require(asset["browser_download_url"] == JsonPrimitive(url))
            val size = asset.getValue("size").jsonPrimitive.long
            require(size in 1..256L * 1024 * 1024)
            val digest = asset.getValue("digest").jsonPrimitive.content
            require(digest.startsWith("sha256:") && shaPattern.matches(digest.drop(7)))
            return CodexPackage(version, json["body"]?.jsonPrimitive?.contentOrNull.orEmpty(), member, url, size, digest.drop(7))
        }
    }

    fun unpack(archive: File, binary: File) {
        check(archive.length() == size && sha256(archive).equals(digest, true)) { "Codex archive SHA-256 mismatch" }
        TarArchiveInputStream(GZIPInputStream(archive.inputStream().buffered())).use { tar ->
            val entry = requireNotNull(tar.nextEntry)
            require(entry.name == member && entry.isFile && !entry.isLink && !entry.isSymbolicLink && !entry.isSparse)
            require(entry.size in 64..MAX_BINARY)
            tar.save(binary, entry.size)
            require(tar.nextEntry == null)
        }
        val header = ByteArray(20)
        binary.inputStream().use { java.io.DataInputStream(it).readFully(header) }
        val machine = if (member.endsWith("-aarch64-unknown-linux-musl")) 183 else 62
        require(header.take(6) == listOf<Byte>(127, 69, 76, 70, 2, 1) &&
            header[18] == machine.toByte() && header[19] == 0.toByte()) { "Invalid Codex ELF" }
    }
}

class CodexCliUpdater @Inject internal constructor(private val installer: ContainerInstaller) {
    private val client = OkHttpClient.Builder().followSslRedirects(false)
        .callTimeout(15, TimeUnit.MINUTES).readTimeout(60, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val url = chain.request().url
            require(url.isHttps && url.port == 443 && url.host in setOf(
                "api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com",
            ))
            chain.proceed(chain.request())
        }.build()

    private fun fetch(url: String, consume: (InputStream) -> Unit) {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.code == 200) { "Codex GitHub HTTP ${response.code}" }
            consume(checkNotNull(response.body).byteStream())
        }
    }

    private fun latest(): Pair<CodexPackage, CodexPackage> {
        val data = java.io.ByteArrayOutputStream()
        fetch("https://api.github.com/repos/openai/codex/releases/latest") { it.transferBounded(data, 2L * 1024 * 1024) }
        val text = data.toString("UTF-8")
        return CodexPackage.parse(text, deviceAbi) to CodexPackage.parse(text, deviceAbi, host = true)
    }

    suspend fun check(): CodexCliRelease = withContext(Dispatchers.IO) {
        val pkg = latest().first
        mutex.withLock { pkg.release(CodexStore(installer.aicodeDir, deviceAbi).currentVersion()) }
    }

    suspend fun install(release: CodexCliRelease): Unit = withContext(Dispatchers.IO) {
        val (pkg, host) = latest()
        require(release.available && pkg.version == release.version) { "Stale Codex release" }
        val store = CodexStore(installer.aicodeDir, deviceAbi)
        require(pkg.release(store.currentVersion()).available)
        val archive = store.temp()
        try {
            fetch(pkg.url) { it.save(archive, pkg.size) }
            currentCoroutineContext().ensureActive()
            val binary = store.temp()
            try {
                pkg.unpack(archive, binary)
                val hash = sha256(binary)
                fetch(host.url) { it.save(archive, host.size) }
                currentCoroutineContext().ensureActive()
                val helper = store.temp()
                try {
                    host.unpack(archive, helper)
                    val hostHash = sha256(helper)
                    mutex.withLock {
                        currentCoroutineContext().ensureActive()
                        store.activate(pkg.version, binary, hash, helper, hostHash)
                    }
                } finally {
                    helper.delete()
                }
            } finally {
                binary.delete()
            }
        } finally {
            archive.delete()
        }
    }
}

internal object BuiltinCodex {
    fun versionForProgram(program: String): String {
        val name = program.substringAfterLast('/')
        return if (name == "codex") BUNDLED else name.removePrefix("codex-").also { require(stable.matches(it)) }
    }

    suspend fun prepare(assets: AssetManager, installer: ContainerInstaller, force: Boolean): String =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val abi = deviceAbi
                val store = CodexStore(installer.aicodeDir, abi)
                fun install(name: String): File {
                    val asset = "codex/$abi/$name"
                    val hash = assets.open("$asset.sha256").bufferedReader().use { it.readText().trim() }
                    return store.bundled(force, hash, name) { assets.open(asset, AssetManager.ACCESS_STREAMING) }
                }
                val target = store.updated()?.second ?: run {
                    install(HOST)
                    install("codex")
                }
                installer.containerPathFor(target)
            }
        }
}

internal class CodexStore(private val root: File, private val abi: String) {
    // 校验记录和暂存文件留在容器绑定目录之外，且与目标在同一文件系统。
    private val privateDir = requireNotNull(root.parentFile)
    private val marker = File(privateDir, "codex-$abi.active")
    private val dir = File(root, "builtin-codex")

    init {
        check(!Files.isSymbolicLink(root.toPath()) && !Files.isSymbolicLink(dir.toPath()))
        check(dir.mkdirs() || dir.isDirectory)
    }

    fun temp(): File = File.createTempFile("codex-", ".tmp", privateDir)
    fun currentVersion() = updated()?.first ?: BUNDLED

    fun updated(): Pair<String, File>? = try {
        if (!Files.isRegularFile(marker.toPath(), NOFOLLOW_LINKS) || marker.length() !in 1..192L) null
        else {
            val record = marker.readText().split(':')
            val version = record.first()
            if (record.size == 3 && stable.matches(version) && newer(version, BUNDLED) &&
                shaPattern.matches(record[1]) && shaPattern.matches(record[2])) {
                val release = File(dir, version)
                val file = File(release, "codex-$version")
                if (Files.isDirectory(release.toPath(), NOFOLLOW_LINKS) && valid(file, record[1]) &&
                    valid(File(release, HOST), record[2])) version to file else null
            } else null
        }
    } catch (_: IOException) {
        null
    }

    fun activate(version: String, binary: File, hash: String, helper: File, hostHash: String) {
        require(stable.matches(version) && newer(version, currentVersion()) &&
            shaPattern.matches(hash) && shaPattern.matches(hostHash))
        val release = File(dir, version)
        check(release.mkdir() || Files.isDirectory(release.toPath(), NOFOLLOW_LINKS))
        val record = temp()
        try {
            record.outputStream().use {
                it.write("$version:$hash:$hostHash".toByteArray())
                it.fd.sync()
            }
            publish(helper, File(release, HOST))
            publish(binary, File(release, "codex-$version"))
            Files.move(record.toPath(), marker.toPath(), ATOMIC_MOVE)
        } finally {
            record.delete()
        }
    }

    fun bundled(force: Boolean, expected: String, name: String = "codex", open: () -> InputStream): File {
        require(shaPattern.matches(expected) && (name == "codex" || name == HOST))
        val target = File(dir, name)
        if (force || !valid(target, expected)) {
            val tmp = temp()
            try {
                open().use { input -> tmp.outputStream().use { out ->
                    input.transferBounded(out, MAX_BINARY)
                    out.fd.sync()
                } }
                check(tmp.length() > 0 && sha256(tmp).equals(expected, true)) { "Codex SHA-256 mismatch" }
                publish(tmp, target)
            } finally {
                tmp.delete()
            }
        }
        return target
    }

    private fun valid(file: File, hash: String): Boolean = try {
        Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() in 1..MAX_BINARY &&
            file.canRead() && file.canExecute() && sha256(file).equals(hash, true)
    } catch (_: IOException) {
        false
    }

    private fun publish(tmp: File, target: File) {
        Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rwx------"))
        check(tmp.canExecute())
        check(!Files.isSymbolicLink(root.toPath()) && !Files.isSymbolicLink(dir.toPath()))
        Files.move(tmp.toPath(), target.toPath(), ATOMIC_MOVE)
    }
}

private fun InputStream.transferBounded(out: OutputStream, limit: Long): Long {
    val buffer = ByteArray(128 * 1024)
    var total = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) return total
        total += count
        require(total <= limit) { "Codex size limit exceeded" }
        out.write(buffer, 0, count)
    }
}

private fun InputStream.save(file: File, size: Long) {
    file.outputStream().use { out ->
        check(transferBounded(out, size) == size) { "Truncated Codex file" }
        out.fd.sync()
    }
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
