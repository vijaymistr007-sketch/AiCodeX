package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.presentation.AgentAttachment
import java.io.File
import java.net.URLDecoder
import java.nio.file.Files

private val artifactLink = Regex("""(?<!!)\[[^\[\]\r\n]{0,512}]\(([^()\r\n]{1,2048})\)""")
private val sensitive = Regex("secret|credential|password|passwd|token|private|api[-_]?key|keystore|cookie|auth|密钥|密码|凭据|私钥|(?:^|[._-])(?:env|keys?|ssh|pem|p12|jks|id_rsa|id_ed25519)(?:[._-]|$)", RegexOption.IGNORE_CASE)
private val documentTypes = mapOf(
    "html" to "text/html", "htm" to "text/html", "md" to "text/markdown",
    "txt" to "text/plain", "csv" to "text/csv", "pdf" to "application/pdf",
    "doc" to "application/msword", "xls" to "application/vnd.ms-excel",
    "ppt" to "application/vnd.ms-powerpoint",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation"
)

internal fun codexArtifacts(content: String, cwd: String): List<AgentAttachment> {
    val root = File(cwd)
    if (!root.isAbsolute || root.parent == null || !runCatching { root.isDirectory && root.canonicalFile == root }.getOrDefault(false)) return emptyList()
    return artifactLink.findAll(content).take(100).mapNotNull { match ->
        runCatching { resolveDocument(root, match.groupValues[1]) }.getOrNull()
    }.distinctBy { it.localPath }.take(10).toList()
}

private fun resolveDocument(root: File, target: String): AgentAttachment? {
    val raw = target.trim().removeSurrounding("<", ">").substringBefore('#')
    val path = URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
    val relative = when {
        path.startsWith("~/workspace/") -> path.removePrefix("~/workspace/")
        path.startsWith("/root/workspace/") -> path.removePrefix("/root/workspace/")
        path.startsWith(root.path + "/") -> path.removePrefix(root.path + "/")
        else -> path.removePrefix("./")
    }
    if (relative.any { it.isISOControl() || it in "\\:?%~" }) return null
    val parts = relative.split('/')
    if (parts.any { it.isBlank() || it != it.trim() || it.startsWith('.') || sensitive.containsMatchIn(it) }) return null
    val mime = documentTypes[parts.last().substringAfterLast('.', "").lowercase()] ?: return null
    var file = root
    for (part in parts) {
        file = File(file, part)
        if (Files.isSymbolicLink(file.toPath())) return null
    }
    if (file.canonicalFile != file || !file.toPath().startsWith(root.toPath()) || !file.isFile || !file.canRead()) return null
    val size = file.length()
    if (size !in 1L..100L * 1024 * 1024) return null
    return AgentAttachment(file.name, "~/workspace/$relative", file.path, mime, size, isImage = false)
}
