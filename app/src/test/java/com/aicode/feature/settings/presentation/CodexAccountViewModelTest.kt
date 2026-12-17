package com.aicode.feature.settings.presentation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodexAccountViewModelTest {
    private fun parse(json: String) = CodexAccountViewModel.parseLogin(Json.parseToJsonElement(json).jsonObject)

    @Test
    fun prefersUserCode() {
        val result = parse("""{"loginId":"a","verificationUrl":"test","userCode":"shown","deviceCode":"other"}""")
        assertEquals(CodexLoginInfo("a", "test", "shown"), result)
    }

    @Test
    fun rejectsIncompleteResponses() {
        assertNull(parse("""{"loginId":"a"}"""))
        assertNull(parse("""{"loginId":"a","verificationUrl":"test","userCode":null}"""))
        assertNull(parse("""{"login":{"login_id":"a","auth_url":" ","user_code":"code"}}"""))
    }
}
