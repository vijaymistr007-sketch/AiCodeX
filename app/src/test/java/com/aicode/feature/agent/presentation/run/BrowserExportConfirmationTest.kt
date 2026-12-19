package com.aicode.feature.agent.presentation.run

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserExportConfirmationTest {
    private fun request(action: String) = BrowserRequest(JsonObject(mapOf("action" to JsonPrimitive(action))))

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

    @Test fun reloadDoesNotExportPageData() {
        assertFalse(request("reload").requiresExportConfirmation(autoApprove = false, localPage = false))
    }
}
