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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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
    fun codexAgentsFollowTheirParentAndReplaceStreamingSnapshots() = runTest {
        val child = AgentMessageEntity("child", "s", "TOOL", "running", 20L, toolName = "codex.agents", isContextExcluded = true)
        seed(child, child.copy(id = "foreign", sessionId = "other"), child.copy(id = "exec", toolName = "codex.exec"),
            child.copy(id = "earlier", content = "completed", timestamp = 12L))
        dao.insert(child.copy(content = "failed", isError = true))
        assertEquals(listOf("completed", "failed"), dao.observeCodexAgents("s").first())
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
