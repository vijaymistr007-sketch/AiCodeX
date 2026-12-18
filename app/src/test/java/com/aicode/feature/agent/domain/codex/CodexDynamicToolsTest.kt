package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodexDynamicToolsTest {
    private fun json(value: String) = Json.parseToJsonElement(value).jsonObject
    private val name = "plugin__demo__run"
    private val spec = json("""{"name":"$name","description":"Run","inputSchema":{"type":"object"}}""")
    private val args = json("""{"nested":[1,true,{"key":null}]}""")
    private val request = """{"threadId":"t","callId":"c","tool":"$name","arguments":$args}"""

    @Test fun registersBrowserOnceAndOnlyAcceptsRegisteredPlugin() {
        val tools = CodexDynamicTools(listOf(CodexBrowserTool.spec, spec, spec))
        assertEquals(listOf(CodexBrowserTool.spec, spec), tools.specs.toList())
        assertEquals(CodexEvent.PluginCall("t", "rpc", name, args), tools.parse("rpc", json(request)))
        assertNull(tools.parse("rpc", json(request.replace(name, "${name}_other"))))
        assertEquals(1, CodexDynamicTools(emptyList()).browserSpecs.size)
        assertEquals(CodexBrowserTool.spec, CodexDynamicTools(emptyList()).browserSpecs.single())
        assertNull(CodexDynamicTools(emptyList()).parse("rpc", json(request)))
    }

    @Test fun rejectsInvalidEnvelopeAndUnregisteredSpecs() {
        val tools = CodexDynamicTools(listOf(spec))
        assertNull(tools.parse("1", json(request.replaceFirst("{", "{\"namespace\":\"other\","))))
        assertNull(tools.parse("1", json(request.replace("\"t\"", "42"))))
        assertNull(tools.parse("1", json(request.replace("\"t\"", "\" \""))))
        assertNull(tools.parse("1", json(request.replace(args.toString(), "[]"))))
        val invalid = json("""{"name":"$name"}""")
        val shell = json(spec.toString().replace(name, "shell"))
        val filtered = CodexDynamicTools(listOf(invalid, shell))
        assertEquals(listOf(CodexBrowserTool.spec), filtered.specs.toList())
        assertNull(filtered.parse("1", json(request)))
    }

    @Test fun browserStillUsesItsOwnArgumentChecks() {
        val tools = CodexDynamicTools(listOf(spec))
        val browser = request.replace(name, "browser")
        assertNull(tools.parse("1", json(browser)))
        val screenshot = json("""{"action":"screenshot"}""")
        assertEquals(CodexEvent.BrowserCall("t", "1", screenshot),
            tools.parse("1", json(browser.replace(args.toString(), screenshot.toString()))))
    }
}
