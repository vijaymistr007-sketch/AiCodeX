package com.aicode.feature.agent.domain.codex

import com.aicode.feature.agent.domain.permission.PermissionDecision
import com.aicode.feature.agent.domain.permission.PermissionRule
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CodexDynamicToolsTest {
    @get:Rule val temp = TemporaryFolder()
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

    @Test fun mcpToolsAreFlattenedAndResolvedBackToServerScope() {
        val tools = CodexDynamicTools(emptyList())
        val status = json("""{"data":[{"name":"demo-server","environmentId":"dev","runtimeStatus":"connected",
            "authStatus":"authenticated","tools":{"read":{"description":"read a file","inputSchema":{"type":"object"}}}}]}""")
        tools.addMcpServers(status)
        val spec = tools.specs.map { it as JsonObject }.single { (it["name"] as? JsonPrimitive)?.content?.startsWith("mcp__") == true }
        val name = (spec["name"] as JsonPrimitive).content
        val args = json("""{"path":"README.md"}""")
        val event = tools.parse("42", json("""{"threadId":"parent","turnId":"turn-1","tool":"$name","namespace":null,"arguments":$args}"""))
            as CodexEvent.McpCall
        assertEquals("demo-server", event.server)
        assertEquals("dev", event.environmentId)
        assertEquals("read", event.tool)
        assertEquals(args, event.arguments)
        assertEquals("turn-1", event.turnId)
    }

    @Test fun disabledAndUnauthenticatedServersCannotRegisterTools() {
        val tools = CodexDynamicTools(emptyList())
        val definitions = """{"read":{"inputSchema":{"type":"object"}}}"""
        tools.addMcpServers(json("""{"data":[
            {"name":"off","runtimeStatus":"disabled","tools":$definitions},
            {"name":"locked","runtimeStatus":"authenticationRequired","tools":$definitions},
            {"name":"guest","runtimeStatus":"connected","authStatus":"notLoggedIn","tools":$definitions}
        ]}"""))
        assertEquals(tools.browserSpecs, tools.specs)
    }

    @Test fun encodedMcpNamesResolveDistinctScopesAndRejectUnknownOrNamespacedCalls() {
        val tools = CodexDynamicTools(emptyList())
        val scopes = mapOf("one" to ("demo" to "dev/a"), "two" to ("demo" to "dev.a"),
            "three" to ("other" to "dev/a"))
        val entries = scopes.entries.joinToString(",") { (label, scope) ->
            """{"name":"${scope.first}","environmentId":"${scope.second}","runtimeStatus":"connected",
                "authStatus":"authenticated","tools":{"read.file":{"description":"$label","inputSchema":{"type":"object"}}}}"""
        }
        tools.addMcpServers(json("""{"data":[$entries]}"""))
        val specs = tools.specs.filterNot { it == CodexBrowserTool.spec }.map { it.jsonObject }
        assertEquals(scopes.size, specs.size)
        val names = mutableSetOf<String>()
        for ((label, scope) in scopes) {
            val spec = specs.single { it["description"] == JsonPrimitive(label) }
            val encoded = (spec["name"] as JsonPrimitive).content
            assertTrue(encoded.matches(Regex("[A-Za-z0-9_-]{1,64}")))
            assertTrue(names.add(encoded))
            assertNull(spec["namespace"])
            val params = json("""{"threadId":"t","turnId":"turn-$label","tool":"$encoded","arguments":$args}""")
            assertEquals(CodexEvent.McpCall("t", "turn-$label", "rpc", scope.first, scope.second, "read.file", args),
                tools.parse("rpc", params))
            assertNull(tools.parse("rpc", JsonObject(params + ("namespace" to JsonPrimitive("other")))))
            assertNull(tools.parse("rpc", JsonObject(params + ("tool" to JsonPrimitive("mcp__unknown")))))
        }
    }

    @Test fun mcpToolNamesPreserveUnambiguousScopes() {
        val tools = CodexDynamicTools(emptyList())
        val definitions = """{"run":{"inputSchema":{"type":"object"}}}"""
        tools.addMcpServers(json("""{"data":[
            {"name":"demo__prod","tools":$definitions},
            {"name":"demo","environmentId":"prod","tools":$definitions},
            {"name":"demo","environmentId":"测试","tools":$definitions},
            {"name":"demo","environmentId":"","tools":$definitions}
        ]}"""))
        val names = tools.specs.drop(1).map { (it.jsonObject.getValue("name") as JsonPrimitive).content }
        assertEquals(4, names.distinct().size)
        assertTrue("mcp__demo__prod__run" in names)
        assertTrue("mcp__demo__run" in names)
        assertTrue(names.all { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) })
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

    @Test fun workspaceReadIsBoundToTheTurnAndCannotEscapeTheProject() {
        val tools = CodexDynamicTools(emptyList(), workspaceBound = true)
        assertTrue(CodexWorkspaceRead.spec in tools.specs)
        fun call(path: String) = json("""{"threadId":"child","turnId":"t","tool":"workspace_read","arguments":{"path":"$path"}}""")
        assertNull(CodexDynamicTools(emptyList()).parse("1", call(".")))
        assertNull(tools.parse("1", JsonObject(call(".") - "turnId")))
        assertNull(tools.parse("1", JsonObject(call(".") + ("namespace" to JsonPrimitive("x")))))
        for (path in listOf(".", "src/main.kt")) {
            assertEquals(CodexEvent.WorkspaceRead("child", "1", path, "t"), tools.parse("1", call(path)))
        }
        for (path in listOf("", "../file", "a/../b", "/root/file", "a//b", ".git/config", ".env.local", "a/.ssh/key",
            "id_ecdsa", "id_dsa", "token.txt", "service-account.json", "google-services.json", ".pypirc")) {
            assertNull(tools.parse("1", call(path)))
        }
        assertEquals(false, CodexWorkspaceRead.allowed(listOf(PermissionRule("readFile", "*", PermissionDecision.DENY))))
    }

    @Test fun workspaceReadRejectsLinksToOtherProjects() {
        val root = temp.newFolder("project").canonicalFile
        val other = temp.newFolder("other").canonicalFile
        root.resolve("file.txt").writeText("project")
        other.resolve("file.txt").writeText("other")
        Files.createSymbolicLink(root.toPath().resolve("link"), other.toPath())
        assertEquals(root, CodexWorkspaceRead.target(root, "."))
        assertEquals(root.resolve("file.txt"), CodexWorkspaceRead.target(root, "file.txt"))
        assertThrows(IllegalArgumentException::class.java) { CodexWorkspaceRead.target(root, "link/file.txt") }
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
