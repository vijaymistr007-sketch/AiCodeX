package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.presentation.AgentAttachment
import java.io.File
import java.net.URLDecoder
import java.nio.file.Files

private val artifactLink = Regex("""!?\[[^\[\]\r\n]{0,512}]\(""")
private val linkTitle = Regex("""\s+(?:"[^"]*"|'[^']*'|\([^()]*\))$""")
private val sensitive = Regex("secret|credential|password|passwd|token|private|api[-_]?key|keystore|cookie|auth|密钥|密码|凭据|私钥|(?:^|[._-])(?:env|keys?|ssh|pem|p12|pfx|jks|id_rsa|id_ed25519|id_ecdsa|id_dsa|google-services|service[-_]?account|kubeconfig|netrc)(?:[._-]|$)", RegexOption.IGNORE_CASE)
private val documentTypes = mapOf(
    "html" to "text/html", "htm" to "text/html", "md" to "text/markdown",
    "txt" to "text/plain", "csv" to "text/csv", "pdf" to "application/pdf",
    "tsv" to "text/tab-separated-values", "markdown" to "text/markdown",
    "odt" to "application/vnd.oasis.opendocument.text",
    "ods" to "application/vnd.oasis.opendocument.spreadsheet",
    "odp" to "application/vnd.oasis.opendocument.presentation",
    "doc" to "application/msword", "xls" to "application/vnd.ms-excel",
    "ppt" to "application/vnd.ms-powerpoint",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation"
)

private val imageTypes = mapOf(
    "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg",
    "gif" to "image/gif", "webp" to "image/webp", "bmp" to "image/bmp",
    "avif" to "image/avif", "heic" to "image/heic", "heif" to "image/heif"
)
private val linkedTypes = mapOf(
    "mp3" to "audio/mpeg", "wav" to "audio/wav", "m4a" to "audio/mp4",
    "ogg" to "audio/ogg", "flac" to "audio/flac", "aac" to "audio/aac",
    "mp4" to "video/mp4", "webm" to "video/webm", "mov" to "video/quicktime",
    "mkv" to "video/x-matroska", "avi" to "video/x-msvideo",
    "zip" to "application/zip", "tar" to "application/x-tar", "gz" to "application/gzip",
    "tgz" to "application/gzip", "7z" to "application/x-7z-compressed", "rar" to "application/vnd.rar",
    "json" to "application/json", "xml" to "application/xml", "css" to "text/css",
    "js" to "text/javascript", "yaml" to "application/yaml", "yml" to "application/yaml"
) + listOf(
    "kt", "kts", "java", "py", "ts", "tsx", "jsx", "vue", "rs", "go", "c", "cpp", "h", "hpp",
    "cs", "swift", "dart", "rb", "php", "sh", "sql", "toml", "gradle"
).associateWith { "text/plain" }

internal fun codexArtifacts(
    content: String,
    cwd: String,
    generatedPaths: List<String> = emptyList()
): List<AgentAttachment> {
    val root = File(cwd)
    if (!root.isAbsolute || root.parent == null || !runCatching { root.isDirectory && root.canonicalFile == root }.getOrDefault(false)) return emptyList()
    val linked = artifactLink.findAll(content).take(100).mapNotNull { match ->
        runCatching {
            val target = linkDestination(content, match.range.last + 1) ?: return@runCatching null
            val path = decodeLink(target)
            resolveArtifact(root, path, linked = true)?.takeIf { it.isImage || !match.value.startsWith('!') }
        }.getOrNull()
    }
    val generated = generatedPaths.asSequence().mapNotNull { target ->
        runCatching {
            val path = if (target.startsWith("file:///")) decodeLink(target) else target
            resolveArtifact(root, path, linked = false)
        }.getOrNull()
    }
    return (linked + generated).distinctBy { it.localPath }.take(10).toList()
}

internal fun revalidateCodexArtifact(root: String, item: AgentAttachment): Boolean = runCatching {
    val base = File(root)
    base.isAbsolute && base.parent != null && base.isDirectory && base.canonicalFile == base &&
        resolveArtifact(base, item.containerPath, linked = true) == item
}.getOrDefault(false)

private fun linkDestination(content: String, start: Int): String? {
    var depth = 0
    var escaped = false
    for (index in start until minOf(content.length, start + 2049)) {
        val ch = content[index]
        if (ch == '\r' || ch == '\n') return null
        if (escaped) {
            escaped = false
            continue
        }
        when (ch) {
            '\\' -> escaped = true
            '(' -> depth++
            ')' -> if (depth > 0) depth-- else {
                return content.substring(start, index).trim().replace(linkTitle, "")
                    .removeSurrounding("<", ">").replace("\\(", "(").replace("\\)", ")")
            }
        }
    }
    return null
}

private fun decodeLink(target: String): String {
    val raw = if (target.startsWith("file:///")) target.removePrefix("file://") else target
    return URLDecoder.decode(raw.substringBefore('#').replace("+", "%2B"), "UTF-8")
}

private fun resolveArtifact(root: File, path: String, linked: Boolean): AgentAttachment? {
    if (path.length !in 1..2048) return null
    val relative = when {
        path.startsWith("~/workspace/") -> path.removePrefix("~/workspace/")
        path.startsWith("/root/workspace/") -> path.removePrefix("/root/workspace/")
        path.startsWith(root.path + "/") -> path.removePrefix(root.path + "/")
        else -> path.removePrefix("./")
    }
    if (relative.any { it.isISOControl() || it in "\\:?%~" }) return null
    val parts = relative.split('/')
    if (parts.any { it.isBlank() || it != it.trim() || it.startsWith('.') || sensitive.containsMatchIn(it) }) return null
    val extension = parts.last().substringAfterLast('.', "").lowercase()
    val mime = documentTypes[extension] ?: imageTypes[extension]
        ?: linkedTypes[extension]?.takeIf { linked } ?: return null
    var file = root
    for (part in parts) {
        file = File(file, part)
        if (Files.isSymbolicLink(file.toPath())) return null
    }
    if (file.canonicalFile != file || !file.toPath().startsWith(root.toPath()) || !file.isFile || !file.canRead()) return null
    val size = file.length()
    if (size !in 1L..100L * 1024 * 1024) return null
    return AgentAttachment(file.name, "~/workspace/$relative", file.path, mime, size, isImage = extension in imageTypes)
}
