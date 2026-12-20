package com.aicode.feature.agent.domain.codex

import com.aicode.feature.agent.domain.model.AgentImage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class CodexImageInputTest {
    private val png = AgentImage("image/png", "AQI=", "/tmp/photo.png")

    private suspend fun turn(imageInput: Boolean?, send: suspend CodexSession.() -> String): JsonObject {
        val params = slot<JsonObject>()
        val client = mockk<CodexAppServerClient> {
            every { events } returns MutableSharedFlow<CodexEvent>()
            coEvery { initialize() } returns Unit
            coEvery { request(CodexMethods.THREAD_RESUME, any()) } returns
                Json.parseToJsonElement("""{"thread":{"id":"main"}}""").jsonObject
            coEvery { request(CodexMethods.TURN_START, capture(params)) } returns
                Json.parseToJsonElement("""{"turn":{"id":"first"}}""").jsonObject
        }
        CodexSession(client, null, resumeId = "main", imageInput = imageInput).send()
        return params.captured
    }

    @Test fun imagesFollowTextAsOrderedDataUrlsInFastTurn() = runBlocking {
        val params = turn(true) {
            startTurn("compare", listOf(png, AgentImage("image/jpeg", "/9j/")), fast = true, hasAttachments = true)
        }
        assertEquals(JsonPrimitive("fast"), params["serviceTier"])
        assertEquals(Json.parseToJsonElement("""[
            {"type":"text","text":"compare"},
            {"type":"image","url":"data:image/png;base64,AQI="},
            {"type":"image","url":"data:image/jpeg;base64,/9j/"}
        ]"""), params["input"])
    }

    @Test fun disabledImageInputKeepsOnlyLiteralText() = runBlocking {
        val params = turn(false) { startTurn("/review", listOf(png)) }
        assertEquals(Json.parseToJsonElement("""[{"type":"text","text":"/review"}]"""), params["input"])
    }

    @Test fun unknownCapabilityAllowsImagesAndSuppressesGoalByDefault() = runBlocking {
        val params = turn(null) { startTurn("/goal clear", listOf(png)) }
        assertEquals(Json.parseToJsonElement("""[
            {"type":"text","text":"/goal clear"},
            {"type":"image","url":"data:image/png;base64,AQI="}
        ]"""), params["input"])
    }

    @Test fun nonImageAttachmentsKeepSlashCommandsAsOrdinaryTurnText() = runBlocking {
        for (text in listOf("/review", "/goal", "/goal clear", "/goal build", "/plan", "/plan build")) {
            val params = turn(true) { startTurn(text, images = emptyList(), fast = false, hasAttachments = true) }
            assertEquals(text, Json.parseToJsonElement("""[{"type":"text","text":"$text"}]"""), params["input"])
        }
    }

    @Test fun steerTargetsOriginalTurnAndSendsMessageIdWithImages() = runBlocking {
        val params = slot<JsonObject>()
        val client = mockk<CodexAppServerClient> {
            coEvery { initialize() } returns Unit
            coEvery { request(CodexMethods.THREAD_RESUME, any()) } returns
                Json.parseToJsonElement("""{"thread":{"id":"main"}}""").jsonObject
            coEvery { request(CodexMethods.TURN_START, any()) } returns
                Json.parseToJsonElement("""{"turn":{"id":"first"}}""").jsonObject
            coEvery { request(CodexMethods.TURN_STEER, capture(params), false) } returns
                Json.parseToJsonElement("""{"turnId":"first"}""").jsonObject
        }
        val session = CodexSession(client, null, resumeId = "main", imageInput = true)
        session.startTurn("begin")
        session.steer("also check", "first", "local-1", listOf(png))
        assertEquals(Json.parseToJsonElement("""{
            "threadId":"main","expectedTurnId":"first","clientUserMessageId":"local-1",
            "input":[{"type":"text","text":"also check"},{"type":"image","url":"data:image/png;base64,AQI="}]
        }"""), params.captured)
        session.retireTurn("first")
        assertEquals(true, runCatching { session.steer("late", "first") }.isFailure)
        coVerify(exactly = 1) { client.request(CodexMethods.TURN_STEER, any(), false) }
    }

    @Test fun modelModalitiesDistinguishImageSupportFromUnknown() = runBlocking {
        val models = CodexBackend(mockk()).collectModels {
            Json.parseToJsonElement("""{"data":[
                {"id":"vision","inputModalities":["text","image"]},
                {"id":"text","inputModalities":["text"]},
                {"id":"missing"},
                {"id":"empty","inputModalities":[]},
                {"id":"unknown","inputModalities":null}
            ]}""").jsonObject
        }
        assertEquals(
            mapOf("vision" to true, "text" to false, "missing" to null, "empty" to null, "unknown" to null),
            models.associate { it.id to it.imageInput }
        )
    }
}
