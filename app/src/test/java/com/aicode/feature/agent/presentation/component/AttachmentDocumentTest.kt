package com.aicode.feature.agent.presentation.component

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AttachmentDocumentTest {
    @get:Rule val folder = TemporaryFolder()

    private fun read(bytes: ByteArray, name: String, mime: String = "application/octet-stream"): String? {
        val file = folder.newFile().apply { writeBytes(bytes) }
        return attachmentDocumentText(file, name, mime)
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { stream ->
            for ((name, text) in entries) {
                stream.putNextEntry(ZipEntry(name))
                stream.write(text.toByteArray())
                stream.closeEntry()
            }
        }
        return output.toByteArray()
    }

    @Test
    fun `preserves source and structured text including whitespace`() {
        val text = "  # 设置\r\n{\"a\":1}\n甲,乙\t3\n"
        for (name in listOf("a.kt", "a.JSON", "a.csv", "a.md", "README", "a.xyz")) {
            assertEquals(text, read(text.toByteArray(), name))
        }
        assertEquals("", read(byteArrayOf(), "empty.txt"))
    }

    @Test
    fun `handles Unicode signatures and Chinese legacy text`() {
        val text = "中文文档，第一行\n第二行"
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            assertEquals(text, read(("\ufeff" + text).toByteArray(charset), "a.txt"))
        }
        assertEquals(text, read(text.toByteArray(Charset.forName("GB18030")), "a.txt"))
    }

    @Test
    fun `rejects binary controls malformed encodings and PDF despite text hints`() {
        for (bytes in listOf(
            byteArrayOf(65, 0, 66), byteArrayOf(1, 2, 3), byteArrayOf(-1, -2, 1),
            byteArrayOf(-17, -69, -65, -1), "%PDF-1.7".toByteArray(),
        )) assertNull(read(bytes, "fake.txt", "text/plain"))
        assertNull(attachmentDocumentText(folder.root, "directory", "text/plain"))
    }

    @Test
    fun `truncation survives partial UTF8 sequences and preserves surrogate pairs`() {
        val text = "a" + "\ud83d\ude00".repeat(150000)
        val result = requireNotNull(read(text.toByteArray(), "big.txt"))
        assertTrue(result.length <= 128 * 1024)
        assertTrue(result.endsWith("（内容已截断）"))
        assertTrue(Charsets.UTF_8.newEncoder().canEncode(result))
    }

    @Test
    fun `reads Word runs and OpenDocument inline spans`() {
        val doc = zip("word/document.xml" to "<w:p xmlns:w='urn:w'><w:r><w:t>A &amp; B</w:t><w:tab/><w:t>C</w:t></w:r></w:p>")
        assertEquals("A & B\tC\n", read(doc, "file.DOCX"))
        val odt = zip("content.xml" to "<text:p xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0'>一<text:span>二</text:span>三</text:p>")
        assertEquals("一二三\n", read(odt, "file.odt"))
    }

    @Test
    fun `resolves rich shared strings after sheets and includes numbers and inline strings`() {
        val data = zip(
            "xl/worksheets/sheet1.xml" to "<row><c t='s'><v>0</v></c><c><v>42</v></c><c t='inlineStr'><is><t>X</t></is></c></row>",
            "xl/sharedStrings.xml" to "<sst><si><r><t>甲</t></r><r><t>乙</t></r></si></sst>",
        )
        assertEquals("工作表 1\n甲乙\t42\tX\t\n", read(data, "file.xlsx"))
    }

    @Test
    fun `sorts slide numbers and accepts MIME without extension`() {
        val data = zip(
            "ppt/slides/slide10.xml" to "<p><t>B</t></p>",
            "ppt/slides/slide2.xml" to "<p><t>A</t></p>",
        )
        val mime = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        assertEquals("幻灯片 2\nA\n幻灯片 10\nB\n", read(data, "file", mime))
    }

    @Test
    fun `rejects declarations malformed XML and excessive nesting`() {
        for (xml in listOf(
            "<!DOCTYPE p [<!ENTITY x SYSTEM 'file:///unused'>]><p>&x;</p>",
            "<!DOCTYPE p SYSTEM 'https://invalid.example/unused'><p>abc</p>",
            "<p>unfinished", "<p>".repeat(100) + "x" + "</p>".repeat(100),
        )) assertNull(read(zip("content.xml" to xml), "file.odt"))
    }

    @Test
    fun `lists names only and enforces entry and inflation limits`() {
        assertEquals("a.txt\nb/c\n", read(zip("a.txt" to "secret", "b/c" to "x"), "file.zip"))
        val many = zip(*Array(513) { "file$it" to "" })
        assertTrue(requireNotNull(read(many, "many.zip")).endsWith("（内容已截断）"))
        val large = zip("media" to "x".repeat(8 * 1024 * 1024 + 1), "content.xml" to "<p>later</p>")
        assertNull(read(large, "large.odt"))
        assertEquals("media\n\n…（内容已截断）", read(large, "large.zip"))
    }
}
