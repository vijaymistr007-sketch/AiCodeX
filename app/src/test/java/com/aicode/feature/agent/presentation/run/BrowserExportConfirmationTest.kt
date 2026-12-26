package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.domain.tool.browser.sameBrowserOrigin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserExportConfirmationTest {
    private fun request(action: String) = BrowserRequest(JsonObject(mapOf("action" to JsonPrimitive(action))))

    @Test fun disablingAutoApprovalWhileWaitingRequiresConfirmationEvenOnLocalPages() = runBlocking {
        val page = request("getText")
        val url = "https://example.org/docs"
        for (local in listOf(true, false)) {
            assertTrue(page.confirmBeforeExport(true, local, url, { false }, { error("no Root check") }))
            assertTrue(page.confirmBeforeExport(false, local, url, { true }, { true }))
        }
        assertFalse(page.confirmBeforeExport(true, true, url, { true }, { error("no Root check") }))
        assertTrue(page.confirmBeforeExport(true, false, url, { true }, { false }))
        assertFalse(page.confirmBeforeExport(true, false, url, { true }, { true }))
        assertFalse(request("reload").confirmBeforeExport(false, false, url, { false }, { false }))
    }

    @Test fun fullAccessAndAutoApprovalTogetherCoverAllBrowserResults() {
        val url = "https://example.org/docs"
        val requests = listOf("status", "getText", "getBackbone", "pageInfo", "links", "console", "screenshot")
            .map(::request) + listOf("find", "wait").map {
                BrowserRequest(JsonObject(mapOf("action" to JsonPrimitive(it), "value" to JsonPrimitive("ready"))))
            }
        for (item in requests) {
            assertFalse(item.action, item.requiresExportConfirmation(true, false, url, fullAccess = true))
            assertTrue(item.action, item.requiresExportConfirmation(false, false, url, fullAccess = true))
            assertTrue(item.action, item.requiresExportConfirmation(true, false, url, fullAccess = false))
        }
        assertFalse(request("listTabs").requiresExportConfirmation(true, false, url, fullAccess = true))
    }

    @Test fun pageExportsSkipConfirmationForAutoApprovedLocalAndLoopbackPages() {
        for (action in listOf("status", "getText", "getBackbone", "console", "screenshot")) {
            val request = request(action)
            assertTrue(action, request.requiresExportConfirmation(autoApprove = false, localPage = false))
            assertTrue(action, request.requiresExportConfirmation(autoApprove = false, localPage = true))
            assertTrue(action, request.requiresExportConfirmation(autoApprove = true, localPage = false))
            assertFalse(action, request.requiresExportConfirmation(autoApprove = true, localPage = true))
            assertFalse(action, request.requiresExportConfirmation(autoApprove = true, localPage = isLoopbackBrowserUrl("http://127.0.0.1:8000")))
            assertFalse(action, request.requiresExportConfirmation(autoApprove = true, localPage = isLoopbackBrowserUrl("http://localhost:8000")))
        }
    }

    @Test fun onlyTabIdsAndEmptyStatusCanSkipPageInspection() {
        for (url in listOf("", "about:blank")) {
            assertTrue(request("status").metadataOnly(url))
            assertTrue(request("listTabs").metadataOnly(url))
            for (action in listOf("handoff", "getText", "screenshot", "getBackbone", "console")) {
                assertFalse(request(action).metadataOnly(url))
            }
        }
        assertTrue(request("listTabs").metadataOnly("https://example.com"))
        assertFalse(request("status").metadataOnly("https://example.com"))
        assertFalse(request("status").metadataOnly("about:blank#fragment"))
    }

    @Test fun publicSearchReadbackFollowsApprovalWithoutGrantingOtherPagesOrScreenshots() {
        val search = BrowserRequest(Json.parseToJsonElement("""{"action":"search","value":"dsh go"}""").jsonObject)
        val url = requireNotNull(search.url)
        for (action in listOf("getBackbone", "getText", "links", "pageInfo")) {
            assertFalse(request(action).requiresExportConfirmation(true, false, url))
            assertTrue(request(action).requiresExportConfirmation(false, false, url))
            for (other in listOf(url.replace(".com/", ".com.example.org/"), url.replace("/search", "/account"),
                url.replace("https:", "http:"), url.substringBefore('?'), "$url&token=test")) {
                assertTrue(request(action).requiresExportConfirmation(true, false, other))
            }
        }
        for (action in listOf("screenshot", "console")) {
            assertTrue(request(action).requiresExportConfirmation(true, false, url))
        }
    }

    @Test fun externalPageExportsStillRequireConfirmation() {
        val request = request("screenshot")
        assertTrue(request.requiresExportConfirmation(autoApprove = true, localPage = isLoopbackBrowserUrl("https://example.com")))
        assertTrue(request.requiresExportConfirmation(autoApprove = true, localPage = false))
    }

    @Test fun tabListingRespectsAutoApprovalEvenOnRemotePages() {
        val tabs = request("listTabs")
        assertTrue(tabs.requiresExportConfirmation(autoApprove = false, localPage = false))
        assertFalse(tabs.requiresExportConfirmation(autoApprove = true, localPage = false))
    }

    @Test fun loopbackDetectionRejectsNonLoopbackAndInvalidUrls() {
        assertTrue(isLoopbackBrowserUrl("http://127.0.0.1:8000"))
        assertTrue(isLoopbackBrowserUrl("http://localhost:8000"))
        assertTrue(isLoopbackBrowserUrl("http://[::1]:8000"))
        assertFalse(isLoopbackBrowserUrl("https://example.com"))
        assertFalse(isLoopbackBrowserUrl("not a url"))
    }

    @Test fun searchesEncodeQueriesAndCannotOverrideTheDestination() {
        val request = BrowserRequest(Json.parseToJsonElement("""{"action":"search","value":"WebGPU & Canvas+"}""").jsonObject)
        assertEquals("https://www.bing.com/search?q=WebGPU+%26+Canvas%2B", request.url)
        assertFalse(request.exports)
        for (args in listOf("""{"action":"search"}""", """{"action":"search","value":" "}""",
            """{"action":"search","value":"test","url":"https://example.org"}""")) {
            assertTrue(runCatching { BrowserRequest(Json.parseToJsonElement(args).jsonObject) }.isFailure)
        }
    }

    @Test fun inspectionActionsKeepExportChecks() {
        for (args in listOf("""{"action":"find","value":"demo"}""", """{"action":"links"}""",
            """{"action":"links","value":"docs"}""", """{"action":"wait","selector":"#ready"}""",
            """{"action":"wait","value":"complete"}""", """{"action":"console","value":"error"}""",
            """{"action":"pageInfo"}""")) {
            val query = BrowserRequest(Json.parseToJsonElement(args).jsonObject)
            assertTrue(query.requiresExportConfirmation(true, false))
            assertTrue(query.requiresExportConfirmation(false, true))
            assertFalse(query.requiresExportConfirmation(true, true))
            assertFalse(query.metadataOnly(""))
        }
        for (args in listOf("""{"action":"wait"}""", """{"action":"wait","selector":"p","value":"x"}""",
            """{"action":"find","value":" "}""", """{"action":"console","value":"clear"}""",
            """{"action":"links","selector":"a"}""", """{"action":"pageInfo","script":"foo"}""")) {
            assertTrue(runCatching { BrowserRequest(Json.parseToJsonElement(args).jsonObject) }.isFailure)
        }
    }

    @Test fun historyChecksSchemeAuthorityAndCredentials() {
        val source = "https://example.org/a"
        assertFalse(request("forward").exports)
        assertTrue(sameBrowserOrigin(source, "https://example.org/b"))
        for (target in listOf("http://example.org", "https://example.org:8443", "https://other.org",
            "https://user@example.org/", "file:///tmp/x")) assertFalse(sameBrowserOrigin(source, target))
    }

    @Test fun linksRevalidatePageOutputBeforeExport() {
        val urls = listOf("https://example.org/docs", "https://example.org/?a=b", "https://example.org/#x",
            "https://example.org/%74oken", "javascript:alert(1)", "https://user@example.org/")
        val links = urls.joinToString(prefix = "[", postfix = "]") { """{"title":"Docs","href":"$it"}""" }
        assertEquals("Docs · https://example.org/docs", browserLinks(links))
        assertEquals("https://example.org/docs", browserLinks(links.replace("Docs", "https://example.org/docs?q=x")))
    }

    @Test fun reloadDoesNotExportPageData() {
        assertFalse(request("reload").requiresExportConfirmation(autoApprove = false, localPage = false))
    }
}
