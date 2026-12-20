package com.aicode.feature.agent.domain.codex

import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CodexThreadBindingTest {
    private val backend = CodexBackend(mockk())
    private val environment = arrayOf("local", "container", "project", "/root/workspace", "provider", "revision")
    private val manual = "904d39806b92b97f2ef87490a03f8151ad67ddedc41d27f76509209977cc57df"
    private val v3 = "b3eb562e2b3fe49a8052610f04ffa2ee71b5386cff3fbead97882c20abb7ef77"
    private val v4 = "dd0aa8f13b663190c7ef8a31a51de23a3d5e6833d02354e8ae60ab20ccd3a7df"

    private fun plan(scope: String? = null, tools: String = "p", mcp: String? = "", history: String? = "recent") =
        backend.threadBinding(environment, scope?.let { it to "thread" }, "m", tools, mcp, history)

    @Test fun freshThreadHasNoUnverifiedHistoryAndNextOpenResumes() {
        val fresh = plan()
        assertNull(fresh.resumeId)
        assertNull(fresh.history)
        assertEquals("thread", plan(fresh.scope).resumeId)
    }

    @Test fun manualResumeAndForkKeepSelectedRollout() {
        for (id in listOf("source", "fork")) {
            val result = Json.parseToJsonElement("""{"thread":{"id":"$id"}}""").jsonObject
            val selected = backend.bindingId(result, "source", id == "fork")
            val binding = backend.threadBinding(environment, manual to selected, "other", "changed", null, "recent")
            assertEquals(id, binding.resumeId)
            assertEquals(manual, binding.scope)
            assertNull(binding.history)
        }
    }

    @Test fun legacyHighAndLowEffortsMigrateOnResume() {
        for ((old, servers) in listOf(v3 to "", v4 to "servers")) {
            val migrated = plan(old, mcp = servers)
            assertEquals("thread", migrated.resumeId)
            assertEquals(plan(mcp = servers).scope, migrated.scope)
        }
    }

    @Test fun workspaceToolUpgradeKeepsVerifiedHistoryAndProtectsRolloutsWithoutHistory() {
        val regular = "$manual:073b853eee84c420989df0a38d60856c5a66a251daf89d59968c58ffec44f9bb"
        val root = "$manual:root-enabled:22955355d633527783e0b512695e0d1661afc1b4a094a6808e015055ea2d084b"
        for (old in listOf(regular, root)) {
            fun upgrade(history: String?) = backend.threadBinding(
                environment, old to "previous", "m", "p", "", history, rootEnabled = old == root
            )
            val next = upgrade("recent")
            assertNotEquals(old, next.scope)
            assertEquals("recent", next.history)
            assertNull(next.resumeId)
            assertEquals("previous", upgrade(null).resumeId)
            assertEquals(old, upgrade(null).scope)
        }
    }

    @Test fun everyEnvironmentFieldIsRequired() {
        for (index in environment.indices) {
            val changed = environment.copyOf().also { it[index] += "-other" }
            for (scope in listOf(manual, v3, v4, plan().scope)) {
                assertThrows(IllegalStateException::class.java) {
                    backend.threadBinding(changed, scope to "thread", "m", "p", if (scope == v4) "servers" else "", "recent")
                }
            }
        }
    }

    @Test fun changedToolsStartWithVerifiedHistoryOnly() {
        val scope = plan().scope
        for (next in listOf(plan(scope, tools = "new"), plan(scope, mcp = "servers"))) {
            assertNull(next.resumeId)
            assertEquals("recent", next.history)
            assertNotEquals(scope, next.scope)
        }
        assertEquals("thread", plan(scope, tools = "new", history = " ").resumeId)
        assertThrows(IllegalStateException::class.java) { plan(v4, mcp = "different") }
    }

    @Test fun unavailableInventoryPreservesKnownBinding() {
        val scope = plan(mcp = "servers").scope
        val retry = plan(scope, mcp = null)
        assertEquals(scope, retry.scope)
        assertEquals("thread", retry.resumeId)
        assertNull(retry.history)
        assertThrows(IllegalStateException::class.java) { plan(v4, mcp = null) }
    }

    @Test fun changingRootAvailabilityStartsASeparateThreadWithRecentHistory() {
        val disabled = plan()
        val enabled = backend.threadBinding(
            environment, disabled.scope to "thread", "m", "p", "", "recent", rootEnabled = true
        )
        assertNull(enabled.resumeId)
        assertEquals("recent", enabled.history)
        assertNotEquals(disabled.scope, enabled.scope)

        val disabledAgain = backend.threadBinding(
            environment, enabled.scope to "root-thread", "m", "p", "", "recent", rootEnabled = false
        )
        assertNull(disabledAgain.resumeId)
        assertEquals("recent", disabledAgain.history)
        assertNotEquals(enabled.scope, disabledAgain.scope)
    }
}
