package com.aicode.feature.agent.presentation.run

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserExportConfirmationTest {
    private fun request(action: String) = BrowserRequest(JsonObject(mapOf("action" to JsonPrimitive(action))))

    @Test fun pageExportsSkipConfirmationOnlyForAutoApprovedLocalPages() {
        for (action in listOf("status", "getText", "getBackbone", "console", "screenshot")) {
            val request = request(action)
            assertTrue(action, request.requiresExportConfirmation(autoApprove = false, localPage = false))
            assertTrue(action, request.requiresExportConfirmation(autoApprove = false, localPage = true))
            assertTrue(action, request.requiresExportConfirmation(autoApprove = true, localPage = false))
            assertFalse(action, request.requiresExportConfirmation(autoApprove = true, localPage = true))
        }
    }

    @Test fun tabListingRespectsAutoApprovalEvenOnRemotePages() {
        val tabs = request("listTabs")
        assertTrue(tabs.requiresExportConfirmation(autoApprove = false, localPage = false))
        assertFalse(tabs.requiresExportConfirmation(autoApprove = true, localPage = false))
    }

    @Test fun reloadDoesNotExportPageData() {
        assertFalse(request("reload").requiresExportConfirmation(autoApprove = false, localPage = false))
    }
}
