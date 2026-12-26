package com.aicode.feature.agent.data.local.dao

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aicode.feature.agent.data.local.database.AgentDatabase
import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
import com.aicode.feature.agent.domain.session.SessionUseCase.Companion.INTERRUPTED_RUN_TEXT
import com.aicode.feature.agent.domain.session.SessionUseCase.Companion.INTERRUPTED_TOOL_TEXT
import com.aicode.feature.agent.domain.session.SessionUseCase.Companion.LEGACY_PENDING_TOOL_MARKER
import com.aicode.feature.agent.domain.session.SessionUseCase.Companion.PENDING_TOOL_MARKER
import com.aicode.feature.agent.presentation.component.sessionActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class AgentMessageRecoveryDaoTest {
    private lateinit var db: AgentDatabase
    private lateinit var dao: AgentMessageDao
    private val marker = AgentMessageEntity(
        "local-run:s:run", "s", "ASSISTANT", "", 10L,
        isCompacted = true, isContextExcluded = true
    )
    private val notice = marker.copy(
        content = INTERRUPTED_RUN_TEXT, timestamp = 11L, isCompacted = false, isError = true
    )
    private val user = AgentMessageEntity("request", "s", "USER", "继续", 9L)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), AgentDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = db.agentMessageDao()
    }

    @After
    fun tearDown() = db.close()

    private suspend fun seed(vararg rows: AgentMessageEntity) {
        db.chatSessionDao().upsertAll(listOf(ChatSessionEntity("s", "session", 1L, 1L)))
        dao.insertAll(rows.toList())
    }

    private suspend fun recover() = dao.recoverInterruptedRuns(
        "local-run:*", INTERRUPTED_RUN_TEXT, PENDING_TOOL_MARKER,
        LEGACY_PENDING_TOOL_MARKER, INTERRUPTED_TOOL_TEXT
    )

    @Test
    fun pagingKeepsTheNewestRowsInActivityOrderWhenTimestampsTie() = runTest {
        val answer = user.copy(id = "z", role = "ASSISTANT", content = "answer")
        val tool = user.copy(id = "tool", role = "TOOL", toolName = "codex.exec")
        seed(
            user, answer, user.copy(id = "next"), tool,
            tool.copy(id = "log", toolName = "codex.team.log"), answer.copy(id = "a")
        )
        val history = dao.observeSessionActivity("s").first()
        assertEquals(listOf("request", "z", "next", "tool", "a"), history.map { it.id })
        for (limit in 1..history.size) {
            val page = dao.getMessagesBySessionPaged("s", limit).first()
            assertEquals(history.takeLast(limit).map { it.id }, page.map { it.id })
        }
    }

    @Test
    fun activityPreviewSkipsLongInvisiblePrefixesWithoutLoadingEntireReplies() = runTest {
        val padding = "\u3164\u200B\u3000".repeat(100)
        val progress = user.copy(
            id = "progress", role = "ASSISTANT", timestamp = 10L, content = padding + "x".repeat(5000)
        )
        seed(
            user, progress,
            progress.copy(id = "empty", timestamp = 11L, content = padding),
            progress.copy(id = "final", timestamp = 12L, content = padding + "ok")
        )
        val rows = dao.observeSessionActivity("s").first()
        assertEquals(listOf("x".repeat(64), "", "ok"), rows.drop(1).map { it.preview })
        val activity = sessionActivity(rows.asSequence(), running = false)
        assertEquals(1, activity.steps)
        assertEquals(3L, activity.elapsedMillis)
    }

    @Test
    fun sessionActivityIncludesEarlierPagesButNotInternalRowsOrOtherSessions() = runTest {
        val tool = AgentMessageEntity("t1", "s", "TOOL", "x".repeat(10000), 12L, toolName = "codex.exec")
        val answer = AgentMessageEntity("answer", "s", "ASSISTANT", "done", 13L, inputTokens = 20)
        seed(
            user.copy(isCompacted = true), tool, answer,
            user.copy(id = "anchor", isCompactionMarker = true),
            answer.copy(id = "summary", isContextSummary = true),
            tool.copy(id = "log", toolName = "codex.team.log"),
            user.copy(id = "u2", timestamp = 14L),
            answer.copy(id = "a2", timestamp = 15L)
        )
        db.chatSessionDao().upsertAll(listOf(ChatSessionEntity("other", "other", 1L, 1L)))
        dao.insert(user.copy(id = "outside", sessionId = "other"))
        val page = dao.getMessagesBySessionPaged("s", 2).first()
        assertEquals(listOf("u2", "a2"), page.map { it.id })
        val rows = dao.observeSessionActivity("s").first()
        assertEquals(listOf("request", "t1", "answer", "u2", "a2"), rows.map { it.id })
        assertEquals("", rows[1].preview)
        assertEquals(20, rows[2].inputTokens)
        val activity = sessionActivity(rows.asSequence(), running = false)
        assertEquals(2, activity.turns)
        assertEquals(1, activity.steps)
        dao.deleteMessagesFromTimestamp("s", 14L)
        val afterRewind = sessionActivity(dao.observeSessionActivity("s").first().asSequence(), running = false)
        assertEquals(1, afterRewind.turns)
        assertEquals(1, afterRewind.steps)
    }

    @Test
    fun toolCompletionKeepsItsPositionBeforeAnInterjection() = runTest {
        seed(user)
        val tool = AgentMessageEntity("tool", "s", "TOOL", "running", 10L, toolName = "codex.exec")
        val extra = user.copy(id = "extra", timestamp = 11L)
        dao.saveTool(tool)
        dao.insert(extra)
        dao.saveTool(tool.copy(content = "done", timestamp = 12L))
        assertEquals(listOf(user, tool.copy(content = "done"), extra), dao.getMessagesBySessionOnce("s"))
    }

    @Test
    fun teamLogsDoNotDisplaceChatMessagesAndStayInTheirOwnThread() = runTest {
        val log = AgentMessageEntity("log", "s", "TOOL", "step", 21L, toolName = "codex.team.log",
            toolArgs = "a", isContextExcluded = true)
        val report = log.copy(id = "report", toolName = "codex.agents", content = "report", timestamp = 20L)
        seed(user, report, log, log.copy(id = "other", sessionId = "b"), log.copy(id = "sibling", toolArgs = "c"))
        dao.insert(log.copy(content = "updated"))
        assertEquals(listOf("updated"), dao.observeTeamLog("s", "a").first())
        assertEquals(listOf(user, report), dao.getMessagesBySessionPaged("s", 2).first())
        assertEquals(listOf(report, user), dao.getMessagesPageDescending("s", null, null, 2))
        assertEquals(2, dao.countMessagesFromTimestamp("s", user.timestamp))
        assertEquals(listOf("report"), dao.observeCodexAgents("s").first())
        assertEquals("report", dao.observeTeamReport("s", "report").first())
        assertNull(dao.observeTeamReport("b", "report").first())
        assertNull(dao.observeTeamReport("s", "log").first())
    }

    @Test
    fun codexAgentsFollowTheirParentAndReplaceStreamingSnapshots() = runTest {
        val child = AgentMessageEntity("child", "s", "TOOL", "running", 20L, toolName = "codex.agents", isContextExcluded = true)
        seed(child, child.copy(id = "foreign", sessionId = "other"), child.copy(id = "exec", toolName = "codex.exec"),
            child.copy(id = "earlier", content = "completed", timestamp = 12L))
        dao.insert(child.copy(content = "failed", isError = true))
        assertEquals(listOf("completed", "failed"), dao.observeCodexAgents("s").first())
    }

    @Test
    fun recoveryStopsOnlyActiveCodexStatusesWithoutMarkerOrInventingEndTimes() = runTest {
        fun snapshot(status: String) = """
            {"tool":"Codex","status":"$status","agents":{
                "worker":{"status":"$status","message":"running","name":"reader","model":"m",
                    "startedAt":123,"endedAt":0,"tokens":456,"files":["a.kt","b.kt"],"activity":"read",
                    "extra":{"status":"running"}},
                "done":{"status":"completed","message":"result","endedAt":234},
                "error":{"status":"failed","message":"failure"},
                "other":{"status":"future","message":""}},"extra":[1,true,null]}
        """.trimIndent()
        val row = AgentMessageEntity(
            "child_turn", "s", "TOOL", snapshot("running"), 20L,
            toolName = "codex.agents", toolCallId = "child_turn", isContextExcluded = true
        )
        seed(user, row)
        recover()
        val expected = row.copy(content = Json.parseToJsonElement(snapshot("unknown")).toString())
        assertEquals(listOf(user, expected), dao.getMessagesBySessionOnce("s"))
        recover()
        assertEquals(listOf(user, expected), dao.getMessagesBySessionOnce("s"))
    }

    @Test
    fun recoveryHandlesParentAndMembersIndependentlyAndPreservesSnapshotOrder() = runTest {
        val parent = AgentMessageEntity(
            "parent", "s", "TOOL", """{"tool":"spawnAgent","status":"inProgress","agents":{}}""", 15L,
            toolName = "codex.agents"
        )
        val statuses = listOf("pendingInit", "pending_init", "active", "RUNNING", "inProgress", "in_progress", "pending")
        val children = statuses.mapIndexed { index, status ->
            parent.copy(
                id = "child-$index", timestamp = 20L + index,
                content = """{"tool":"wait","status":"completed","agents":{"a":{"status":"$status","message":"partial"}}}"""
            )
        }
        seed(user, marker, *children.reversed().toTypedArray(), parent)
        recover()
        assertEquals(
            listOf(parent.content.replace("inProgress", "unknown")) + children.mapIndexed { index, row ->
                row.content.replace(statuses[index], "unknown")
            },
            dao.observeCodexAgents("s").first()
        )
        assertEquals(notice.copy(timestamp = children.last().timestamp + 1), dao.getMessageById(marker.id))
    }

    @Test
    fun recoverySkipsMalformedAndUnrelatedRowsAndContinuesAcrossPages() = runTest {
        val row = AgentMessageEntity(
            "agent", "s", "TOOL", """{"tool":"Codex","status":"running","agents":{}}""", 20L,
            toolName = "codex.agents"
        )
        val unchanged = listOf(
            row.copy(id = "broken", content = """{"status":"running","agents":{"""),
            row.copy(id = "array", content = """["running"]"""),
            row.copy(id = "wrong-shape", content = """{"status":"running","agents":null}"""),
            row.copy(
                id = "failed", isError = true,
                content = """{ "tool":"Codex", "status":"failed", "agents":{"a":{"status":"errored","message":"running"}} }"""
            ),
            row.copy(id = "log", toolName = "codex.team.log"),
            row.copy(id = "quoted", role = "USER")
        )
        val active = List(70) { row.copy(id = "agent-$it", sessionId = if (it % 2 == 0) "s" else "other") }
        seed(*unchanged.toTypedArray(), *active.toTypedArray())
        recover()
        for (original in unchanged) assertEquals(original, dao.getMessageById(original.id))
        for (original in active) {
            assertEquals(original.copy(content = original.content.replace("running", "unknown")), dao.getMessageById(original.id))
        }
    }

    @Test
    fun interruptedRunRevealsOneContextExcludedNoticeEvenAfterRepeatedRecovery() = runTest {
        seed(user, marker)
        recover()
        assertEquals(listOf(user, notice), dao.getMessagesBySessionOnce("s"))
        recover()
        assertEquals(listOf(user, notice), dao.getMessagesBySessionOnce("s"))
    }

    @Test
    fun sameTurnInterjectionKeepsNoticeAfterLastMessage() = runTest {
        val interjection = user.copy(id = "extra", content = "再检查一次", timestamp = 30L)
        seed(user, marker, interjection)
        recover()
        assertEquals(
            listOf(user, interjection, notice.copy(timestamp = 31L)),
            dao.getMessagesBySessionOnce("s")
        )
    }

    @Test
    fun priorReplyRecoveryNoticeAndInternalRowsDoNotSuppressInterruption() = runTest {
        val prior = AgentMessageEntity("prior", "s", "ASSISTANT", "上一轮", 8L)
        val recovered = notice.copy(id = "local-run:s:old")
        val summary = prior.copy(id = "summary", timestamp = 12L, isContextSummary = true)
        val anchor = prior.copy(id = "anchor", timestamp = 13L, isCompactionMarker = true)
        val foreign = prior.copy(id = "foreign", sessionId = "other", timestamp = 99L)
        seed(prior, user, marker, recovered, summary, anchor, foreign)
        recover()
        assertEquals(
            listOf(prior, user, recovered, summary, anchor, notice.copy(timestamp = 14L)),
            dao.getMessagesBySessionOnce("s")
        )
        assertEquals(foreign, dao.getMessageById(foreign.id))
    }

    @Test
    fun laterAssistantWinsByInsertionOrderEvenWithClockRollbackOrTie() = runTest {
        val reply = AgentMessageEntity("reply", "s", "ASSISTANT", "完成", 5L)
        val second = marker.copy(id = "local-run:s:second")
        val tied = reply.copy(id = "tied", timestamp = second.timestamp)
        seed(user, marker, reply)
        recover()
        assertEquals(listOf(reply, user), dao.getMessagesBySessionOnce("s"))
        dao.insertAll(listOf(second, tied))
        recover()
        assertEquals(listOf(reply, user, tied), dao.getMessagesBySessionOnce("s"))
    }

    @Test
    fun cleanupDiscardsOrphanMarkerAndPreservesUnrelatedHiddenRows() = runTest {
        val orphan = marker.copy(id = "local-run:gone:run", sessionId = "gone")
        val unrelated = orphan.copy(id = "ordinary")
        val included = orphan.copy(id = "local-run:gone:included", isContextExcluded = false)
        val visible = orphan.copy(id = "local-run:gone:visible", isCompacted = false)
        seed(orphan, unrelated, included, visible)
        recover()
        assertNull(dao.getMessageById(orphan.id))
        for (row in listOf(unrelated, included, visible)) {
            assertEquals(row, dao.getMessageById(row.id))
        }
    }

    @Test
    fun onlyExactCurrentAndLegacyPendingToolRowsAreInterrupted() = runTest {
        val pending = AgentMessageEntity(
            "pending", "s", "TOOL", "$PENDING_TOOL_MARKER readFile", 20L,
            toolCallId = "call", toolName = "readFile", toolArgs = "{}"
        )
        val legacy = pending.copy(
            id = "legacy", toolCallId = "old", content = "$LEGACY_PENDING_TOOL_MARKER readFile"
        )
        val unchanged = listOf(
            pending.copy(id = "done", content = "file contents"),
            pending.copy(id = "suffix", content = "${pending.content} finished"),
            legacy.copy(id = "newline", content = "${legacy.content}\nresult"),
            pending.copy(id = "different", toolName = "writeFile"),
            pending.copy(id = "spacing", content = "$PENDING_TOOL_MARKER  readFile"),
            pending.copy(id = "missing", toolCallId = null),
            pending.copy(id = "empty", toolName = "", content = "$PENDING_TOOL_MARKER "),
            pending.copy(id = "failed", isError = true),
            pending.copy(id = "compacted", isCompacted = true),
            pending.copy(id = "quoted", role = "USER")
        )
        seed(pending, legacy, *unchanged.toTypedArray())
        recover()
        for (row in listOf(pending, legacy)) {
            assertEquals(
                row.copy(content = INTERRUPTED_TOOL_TEXT, isError = true, isContextExcluded = true),
                dao.getMessageById(row.id)
            )
        }
        for (row in unchanged) assertEquals(row.id, row, dao.getMessageById(row.id))
    }
}
