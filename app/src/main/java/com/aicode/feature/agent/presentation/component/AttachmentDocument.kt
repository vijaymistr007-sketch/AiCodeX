package com.aicode.feature.agent.presentation.component

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

private const val TEXT_BYTES = 512 * 1024
private const val MAX_CHARS = 128 * 1024
private const val ZIP_BYTES = 8 * 1024 * 1024
private const val MAX_ENTRIES = 512
private const val TRUNCATED = "\n…（内容已截断）"

internal fun attachmentDocumentText(file: File, fileName: String, mimeType: String): String? {
    return try {
        val path = file.toPath()
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null
        val extension = fileName.substringAfterLast('.', "").lowercase()
        val mime = mimeType.substringBefore(';').trim().lowercase()
        if (mime.startsWith("image/") || mime == "application/pdf" || extension == "pdf") return null
        Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).buffered().use { input ->
            input.mark(8)
            val header = input.prefix(5)
            input.reset()
            when {
                header.startsWithBytes(0x50, 0x4b, 3, 4) -> {
                    if (file.length() > 32L * 1024 * 1024) return null
                    archiveText(input, extension, mime)
                }
                header.startsWithBytes(0x50, 0x4b, 5, 6) -> if (file.length() >= 22) "空 ZIP 文件" else null
                header.contentEquals("%PDF-".toByteArray()) -> null
                else -> {
                    val bytes = input.prefix(TEXT_BYTES)
                    val more = input.read() != -1
                    val text = decodeDocument(bytes, more, extension, mime) ?: return null
                    DocumentPreview().apply { add(text) }.finish(more)
                }
            }
        }
    } catch (_: Exception) {
        null
    }
}

private fun InputStream.prefix(limit: Int): ByteArray {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(minOf(8192, limit))
    while (result.size() < limit) {
        val count = read(buffer, 0, minOf(buffer.size, limit - result.size()))
        if (count < 0) break
        result.write(buffer, 0, count)
    }
    return result.toByteArray()
}

private fun ByteArray.startsWithBytes(vararg values: Int) =
    size >= values.size && values.indices.all { this[it] == values[it].toByte() }

private fun ByteArray.decodeStrict(charset: Charset, offset: Int, more: Boolean): String? {
    val input = ByteBuffer.wrap(this, offset, size - offset)
    val output = CharBuffer.allocate(size + 1)
    val result = charset.newDecoder().decode(input, output, !more)
    if (!result.isUnderflow) return null
    output.flip()
    return output.toString()
}

private fun decodeDocument(bytes: ByteArray, more: Boolean, extension: String, mime: String): String? {
    val text = when {
        bytes.startsWithBytes(0xef, 0xbb, 0xbf) -> bytes.decodeStrict(Charsets.UTF_8, 3, more)
        bytes.startsWithBytes(0xff, 0xfe) -> bytes.decodeStrict(Charsets.UTF_16LE, 2, more)
        bytes.startsWithBytes(0xfe, 0xff) -> bytes.decodeStrict(Charsets.UTF_16BE, 2, more)
        else -> bytes.decodeStrict(Charsets.UTF_8, 0, more) ?: run {
            val likelyText = mime.startsWith("text/") || extension in setOf(
                "txt", "csv", "tsv", "md", "json", "xml", "log", "ini", "properties", "html",
                "java", "kt", "py", "js", "c", "cpp", "h", "sql", "yaml", "yml", "srt",
            )
            val gb = bytes.decodeStrict(Charset.forName("GB18030"), 0, more) ?: return null
            val chinese = gb.count { it in '\u4e00'..'\u9fff' }
            if (chinese < (if (likelyText) 2 else 4) || chinese * 2 < gb.count { it.code > 127 }) return null
            gb
        }
    } ?: return null
    return text.takeUnless { value ->
        value.any { (it.isISOControl() && it !in "\t\r\n\u000c") || it in '\ue000'..'\uf8ff' || it == '\ufffd' }
    }
}

private class DocumentPreview {
    private val value = StringBuilder()
    var full = false
        private set

    fun add(text: String) {
        val length = minOf(text.length, MAX_CHARS - value.length)
        value.append(text, 0, length)
        if (length < text.length) full = true
    }

    fun finish(more: Boolean = false): String {
        if (full || more) {
            value.setLength(minOf(value.length, MAX_CHARS - TRUNCATED.length))
            if (value.lastOrNull()?.isHighSurrogate() == true) value.setLength(value.length - 1)
            value.append(TRUNCATED)
        }
        return value.toString()
    }
}

private fun archiveText(input: InputStream, extension: String, mime: String): String? {
    val format = when {
        extension in setOf("docx", "xlsx", "pptx", "odt", "ods", "odp") -> extension
        "wordprocessingml" in mime -> "docx"
        "spreadsheetml" in mime -> "xlsx"
        "presentationml" in mime -> "pptx"
        "opendocument" in mime -> "odt"
        else -> "zip"
    }
    val sheet = Regex("xl/worksheets/sheet([0-9]{1,9})\\.xml")
    val slide = Regex("ppt/slides/slide([0-9]{1,9})\\.xml")
    val parts = sortedMapOf<Int, ByteArray>()
    val preview = DocumentPreview()
    var remaining = ZIP_BYTES
    var limited = false
    ZipInputStream(input).use { zip ->
        var count = 0
        val scratch = ByteArray(8192)
        while (true) {
            val entry = zip.nextEntry ?: break
            if (++count > MAX_ENTRIES || entry.name.length > 1024) {
                limited = true
                break
            }
            val name = entry.name
            val index = when (format) {
                "docx" -> if (name == "word/document.xml") 1 else null
                "xlsx" -> if (name == "xl/sharedStrings.xml") -1 else sheet.matchEntire(name)?.groupValues?.get(1)?.toInt()
                "pptx" -> slide.matchEntire(name)?.groupValues?.get(1)?.toInt()
                "zip" -> {
                    preview.add(name.map { if (it.isISOControl()) ' ' else it }.joinToString("") + "\n")
                    null
                }
                else -> if (name == "content.xml") 1 else null
            }
            if (preview.full) break
            // nextEntry 会读完上一个条目，跳过的资源也必须在预算内读到 EOF。
            if (index != null) {
                val data = zip.prefix(remaining + 1)
                remaining -= data.size
                if (remaining < 0) return null
                parts[index] = data
                continue
            }
            while (remaining >= 0) {
                val read = zip.read(scratch, 0, minOf(scratch.size, remaining + 1))
                if (read < 0) break
                remaining -= read
            }
            if (remaining < 0) {
                limited = true
                break
            }
        }
    }
    val shared = mutableListOf<String>()
    for ((index, bytes) in parts) {
        if (preview.full) break
        if (index >= 0 && format == "xlsx") preview.add("工作表 $index\n")
        if (index >= 0 && format == "pptx") preview.add("幻灯片 $index\n")
        val offset = if (bytes.startsWithBytes(0xef, 0xbb, 0xbf)) 3 else 0
        val xml = bytes.decodeStrict(Charsets.UTF_8, offset, false) ?: return null
        if ("<!DOCTYPE" in xml || "<!ENTITY" in xml || '\u0000' in xml) return null
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        factory.newSAXParser().parse(InputSource(StringReader(xml)), OfficeHandler(preview, shared))
    }
    return preview.finish(limited).takeIf { it.isNotBlank() && (format == "zip" || parts.keys.any { key -> key >= 0 }) }
}

private class OfficeHandler(
    private val preview: DocumentPreview,
    private val shared: MutableList<String>,
) : DefaultHandler() {
    private var depth = 0
    private var paragraph = false
    private var capture = false
    private var sharedCell = false
    private var collecting = false
    private val buffer = StringBuilder()

    override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException("External entity")

    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
        if (++depth > 96 || attributes.length > 128) throw SAXException("XML limit")
        when (localName) {
            "p", "h" -> paragraph = "opendocument" in uri || uri.isEmpty()
            "tab" -> preview.add("\t")
            "br", "line-break", "cr" -> preview.add("\n")
            "s" -> if (paragraph) preview.add(" ")
            "si" -> {
                if (collecting) throw SAXException("Nested string")
                collecting = true
                buffer.clear()
            }
            "c" -> {
                sharedCell = attributes.getValue("t") == "s"
                buffer.clear()
            }
            "t", "v" -> capture = true
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (preview.full) return
        if (capture && (collecting || sharedCell)) buffer.append(ch, start, length)
        else if (capture || (paragraph && !isLineWhitespace(ch, start, length))) preview.add(String(ch, start, length))
    }

    private fun isLineWhitespace(ch: CharArray, start: Int, length: Int): Boolean =
        (start until start + length).all { ch[it] in "\r\n\t" }

    override fun endElement(uri: String, localName: String, qName: String) {
        depth--
        when (localName) {
            "p", "h" -> {
                paragraph = false
                preview.add("\n")
            }
            "si" -> {
                if (shared.size >= 100000) throw SAXException("String limit")
                shared.add(buffer.toString())
                collecting = false
            }
            "t", "v" -> {
                capture = false
                if (!preview.full && sharedCell && localName == "v") {
                    buffer.toString().trim().toIntOrNull()?.let { shared.getOrNull(it) }?.let(preview::add)
                }
            }
            "c" -> {
                sharedCell = false
                preview.add("\t")
            }
            "row", "table-row" -> preview.add("\n")
        }
    }
}
