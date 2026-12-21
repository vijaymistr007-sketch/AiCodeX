package ai.antigem.ui.drawer

import ai.antigem.data.teams.ChatKind
import ai.antigem.data.teams.ChatLine
import ai.antigem.data.teams.TeamChat
import ai.antigem.data.teams.store.TeamsDb
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class TeamChatListTest {
    @Test fun batchBadgesMatchTheSingleChatQueryAndExcludeSideThreads() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("history-test-", ".db", context.cacheDir)
        try {
            TeamsDb(context, file).use { db ->
                val group = TeamChat("group", ChatKind.GROUP, "G", emptyList(), updatedAt = 20)
                val side = TeamChat("side", ChatKind.SIDE, "S", emptyList(), updatedAt = 10)
                val read = db.addLine(ChatLine(chatId = group.id, speaker = "member", text = "Read", level = 2))
                db.putChat(group.copy(lastReadSeq = read))
                db.putChat(side)
                db.addLine(ChatLine(chatId = group.id, speaker = "user", text = "Mine", level = 2))
                db.addLine(ChatLine(chatId = group.id, speaker = "member", text = "Log", level = 0))
                db.addLine(ChatLine(chatId = group.id, speaker = "member", text = "New", level = 1))
                db.addLine(ChatLine(chatId = side.id, speaker = "member", text = "Side", level = 2))
                val result = db.chatList()
                assertEquals(db.chats(), result.chats)
                assertEquals(mapOf(group.id to db.unreadFor(group.id, read)), result.unread)
            }
        } finally {
            android.database.sqlite.SQLiteDatabase.deleteDatabase(file)
        }
    }
}
