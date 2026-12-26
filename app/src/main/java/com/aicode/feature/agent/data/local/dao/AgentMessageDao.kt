package com.aicode.feature.agent.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.presentation.BLANK_GLYPH_CODE_POINTS
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 截取预览前去掉常见空白和模型输出的填充字符，避免长串不可见前缀遮住正文。
private val activityTrimChars = " \t\r\n\u00a0\u3000" + BLANK_GLYPH_CODE_POINTS.joinToString("")

@Dao
interface AgentMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: AgentMessageEntity)

    @Query("SELECT timestamp FROM agent_messages WHERE id = :id AND sessionId = :sessionId AND role = 'TOOL'")
    suspend fun toolTimestamp(sessionId: String, id: String): Long?

    @Transaction
    suspend fun saveTool(message: AgentMessageEntity) {
        val started = toolTimestamp(message.sessionId, message.id)
        insert(if (started == null) message else message.copy(timestamp = started))
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(messages: List<AgentMessageEntity>)

    @Query("SELECT * FROM agent_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    fun getMessagesBySession(sessionId: String): Flow<List<AgentMessageEntity>>

    /**
     * 分页读取当前会话消息。
     *
     * 走只读事务执行：一页可能横跨多个 CursorWindow，框架游标在翻页时会重跑语句，
     * 若此时同会话的消息被并发删除，窗口里的行数与首次计数的行数不再一致，
     * getString 会抛 "Couldn't read row N, col 0 from CursorWindow"。
     * 同毫秒内按 rowid 取最新的 N 条，再按与 observeSessionActivity 一致的顺序展示。
     */
    @Transaction
    @Query("""
        SELECT * FROM agent_messages WHERE rowid IN (
            SELECT rowid FROM agent_messages
            WHERE sessionId = :sessionId AND (toolName IS NULL OR toolName != 'codex.team.log')
            ORDER BY timestamp DESC, rowid DESC LIMIT :limit
        )
        ORDER BY timestamp, rowid
    """)
    fun getMessagesBySessionPaged(sessionId: String, limit: Int): Flow<List<AgentMessageEntity>>

    /**
     * 统计整个会话，不依赖聊天列表的分页。保留被压缩的原始历史，跳过内部摘要、锚点和团队日志。
     * 只需辨认通知前缀和助手正文是否可见，不把工具输出、附件与思考过程读进内存。
     */
    @Transaction
    @Query("""
        SELECT id, role, timestamp, toolName,
               CASE role WHEN 'USER' THEN substr(content, 1, 64)
                         WHEN 'ASSISTANT' THEN substr(ltrim(content, :trimChars), 1, 64)
                         ELSE '' END AS preview,
               CASE WHEN attachmentsJson IS NOT NULL AND attachmentsJson NOT IN ('', '[]')
                    THEN 1 ELSE 0 END AS hasAttachments,
               inputTokens, cachedInputTokens, outputTokens, ttfbMillis, generationWindowMillis
        FROM agent_messages
        WHERE sessionId = :sessionId AND isContextSummary = 0 AND isCompactionMarker = 0
          AND (toolName IS NULL OR toolName != 'codex.team.log')
        ORDER BY timestamp, rowid
    """)
    fun observeSessionActivity(
        sessionId: String,
        trimChars: String = activityTrimChars
    ): Flow<List<SessionActivityRow>>

    @Transaction
    @Query("SELECT content FROM agent_messages WHERE sessionId = :sessionId AND role = 'TOOL' AND toolName = 'codex.agents' ORDER BY timestamp ASC, id ASC")
    fun observeCodexAgents(sessionId: String): Flow<List<String>>

    @Query("SELECT content FROM agent_messages WHERE sessionId = :sessionId AND id = :reportId AND role = 'TOOL' AND toolName = 'codex.agents'")
    fun observeTeamReport(sessionId: String, reportId: String): Flow<String?>

    @Transaction
    @Query("SELECT content FROM agent_messages WHERE sessionId = :sessionId AND toolName IN ('codex.team.log', 'codex.team.exchange') AND toolArgs = :threadId ORDER BY timestamp, id")
    fun observeTeamLog(sessionId: String, threadId: String): Flow<List<String>>

    /** 一次性读取（非 Flow），用于跨请求重建上下文历史。 */
    @Query("SELECT * FROM agent_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getMessagesBySessionOnce(sessionId: String): List<AgentMessageEntity>

    /**
     * 按时间倒序读取一页消息，供插件只读会话内容。
     * [before] / [after] 为空表示不设该边界；返回按 timestamp 倒序，调用方需要时可再反转。
     */
    @Query(
        """
        SELECT * FROM agent_messages
        WHERE sessionId = :sessionId
          AND (toolName IS NULL OR toolName != 'codex.team.log')
          AND (:before IS NULL OR timestamp < :before)
          AND (:after IS NULL OR timestamp > :after)
        ORDER BY timestamp DESC
        LIMIT :limit
        """
    )
    suspend fun getMessagesPageDescending(
        sessionId: String,
        before: Long?,
        after: Long?,
        limit: Int
    ): List<AgentMessageEntity>

    @Query("DELETE FROM agent_messages WHERE sessionId = :sessionId")
    suspend fun deleteBySession(sessionId: String)

    @Query("SELECT * FROM agent_messages WHERE sessionId = :sessionId AND isCompacted = 0 AND isContextExcluded = 0 ORDER BY timestamp ASC, id ASC")
    suspend fun getCompactionCandidates(sessionId: String): List<AgentMessageEntity>

    @Query("UPDATE agent_messages SET isCompacted = 1, compactedBySummaryId = :summaryId WHERE sessionId = :sessionId AND id IN (:headIds) AND isCompacted = 0 AND isContextExcluded = 0")
    suspend fun markMessagesCompactedByIds(sessionId: String, headIds: List<String>, summaryId: String): Int

    @Query("UPDATE chat_sessions SET lastInputTokens = 0 WHERE id = :sessionId")
    suspend fun resetLastInputTokens(sessionId: String)

    @Transaction
    suspend fun commitCompaction(
        sessionId: String,
        headIds: List<String>,
        messages: List<AgentMessageEntity>,
        summaryId: String,
        expectedHistory: List<AgentMessageEntity>
    ) {
        check(getCompactionCandidates(sessionId) == expectedHistory) { "History changed while summarizing" }
        for (ids in headIds.chunked(900)) {
            check(markMessagesCompactedByIds(sessionId, ids, summaryId) == ids.size) { "Compaction candidates changed" }
        }
        insertAll(messages)
        resetLastInputTokens(sessionId)
    }

    /**
     * 恢复「所有者摘要已不存在」的压缩行，含被更晚压缩吞掉的旧摘要与压缩标记。返回受影响行数。
     * 回退点在压缩之前时，该压缩的摘要被删掉，它覆盖的历史才需要重新参与回放。
     */
    @Query(
        """
        UPDATE agent_messages SET isCompacted = 0, compactedBySummaryId = NULL
        WHERE sessionId = :sessionId
          AND isCompacted = 1
          AND isContextExcluded = 0
          AND compactedBySummaryId IS NOT NULL
          AND NOT EXISTS (SELECT 1 FROM agent_messages s WHERE s.id = agent_messages.compactedBySummaryId)
        """
    )
    suspend fun restoreCompactedByMissingSummary(sessionId: String): Int

    /**
     * 旧版压缩没有逐条摘要归属（[AgentMessageEntity.compactedBySummaryId] 为空）：
     * 无法判断归属哪个摘要，只在会话已无存活摘要（压缩被整体撤销）时恢复。
     */
    @Query(
        """
        UPDATE agent_messages SET isCompacted = 0, compactedBySummaryId = NULL
        WHERE sessionId = :sessionId
          AND isCompacted = 1
          AND isContextExcluded = 0
          AND isContextSummary = 0
          AND isCompactionMarker = 0
          AND compactedBySummaryId IS NULL
          AND NOT EXISTS (SELECT 1 FROM agent_messages s WHERE s.sessionId = :sessionId AND s.isContextSummary = 1 AND s.isCompacted = 0)
        """
    )
    suspend fun restoreUnattributedCompactedWithoutSummary(sessionId: String): Int

    @Transaction
    suspend fun rewindConversation(sessionId: String, cutoff: Long) {
        // 先删回滚点及之后：落在该范围内的压缩摘要一并删除，留在库里的才是回退点之前已生效的摘要。
        deleteMessagesFromTimestamp(sessionId, cutoff)
        // 压缩链逐层恢复：被删摘要吞掉的旧摘要本身也带 isCompacted 标记，需先恢复为存活，
        // 它覆盖的历史才能继续留在压缩状态。每轮解开一层，直到没有归属失效的压缩行为止。
        while (restoreCompactedByMissingSummary(sessionId) > 0) {
            // 仅用于迭代至收敛，无循环体。
        }
        restoreUnattributedCompactedWithoutSummary(sessionId)
        resetLastInputTokens(sessionId)
    }

    @Query("DELETE FROM agent_messages")
    suspend fun deleteAllMessages()

    @Query("SELECT * FROM agent_messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: String): AgentMessageEntity?

    /** 会话是否已有任何消息（LIMIT 1 快速判断，避免全量读取）。 */
    @Query("SELECT EXISTS(SELECT 1 FROM agent_messages WHERE sessionId = :sessionId LIMIT 1)")
    suspend fun hasMessages(sessionId: String): Boolean

    @Query("UPDATE agent_messages SET content = :content WHERE id = :id")
    suspend fun updateMessageContent(id: String, content: String)

    /** 清掉指定消息的 thinking 快照：签名校验失败后降级恢复，避免下一轮继续原样回传。 */
    @Query("UPDATE agent_messages SET signature = NULL, thinkingBlocksJson = NULL WHERE id IN (:ids)")
    suspend fun clearThinkingSnapshots(ids: List<String>)

    @Query("DELETE FROM agent_messages WHERE id = :id")
    suspend fun deleteMessageById(id: String)

    @Query("DELETE FROM agent_messages WHERE sessionId = :sessionId AND timestamp >= :cutoffTimestamp")
    suspend fun deleteMessagesFromTimestamp(sessionId: String, cutoffTimestamp: Long)

    @Query("DELETE FROM agent_messages WHERE sessionId = :sessionId AND timestamp > :cutoffTimestamp")
    suspend fun deleteMessagesAfterTimestamp(sessionId: String, cutoffTimestamp: Long)

    @Query("""
        UPDATE agent_messages SET content = :interruptedContent, isError = 1, isContextExcluded = 1
        WHERE role = 'TOOL' AND isError = 0 AND isCompacted = 0
          AND toolName IS NOT NULL AND toolName != '' AND toolCallId IS NOT NULL
          AND content IN (:marker || ' ' || toolName, :legacyMarker || ' ' || toolName)
    """)
    suspend fun markPendingToolsInterrupted(marker: String, legacyMarker: String, interruptedContent: String): Int

    // 同毫秒写入和系统时钟回拨时，按实际插入顺序识别已落库的回复或后续回合。
    @Query("""
        UPDATE agent_messages SET content = :notice, isCompacted = 0, isError = 1,
            timestamp = (SELECT MAX(m.timestamp) + 1 FROM agent_messages m WHERE m.sessionId = agent_messages.sessionId)
        WHERE id GLOB :pattern AND role = 'ASSISTANT' AND content = '' AND isCompacted = 1 AND isContextExcluded = 1
          AND EXISTS (SELECT 1 FROM chat_sessions s WHERE s.id = agent_messages.sessionId)
          AND NOT EXISTS (SELECT 1 FROM agent_messages m WHERE m.sessionId = agent_messages.sessionId
              AND m.rowid > agent_messages.rowid AND m.role = 'ASSISTANT'
              AND m.id NOT LIKE 'local-run:%'
              AND m.isContextSummary = 0 AND m.isCompactionMarker = 0)
    """)
    suspend fun revealInterruptedRuns(pattern: String, notice: String): Int

    @Query("""
        DELETE FROM agent_messages WHERE id GLOB :pattern AND role = 'ASSISTANT'
          AND content = '' AND isCompacted = 1 AND isContextExcluded = 1
    """)
    suspend fun discardRunMarkers(pattern: String)

    data class CodexRecoveryRow(val rowKey: Long, val id: String, val content: String) {
        fun recoveredContent(): String? {
            val snapshot = try {
                Json.parseToJsonElement(content)
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (snapshot !is JsonObject) return null
            val agents = snapshot["agents"] as? JsonObject ?: return null

            fun recoverStatus(value: JsonObject) =
                when ((value["status"] as? JsonPrimitive)?.content?.lowercase()) {
                    "running", "active", "inprogress", "in_progress", "pending", "pendinginit", "pending_init" -> {
                        val unknown = JsonPrimitive("unknown")
                        JsonObject(value + ("status" to unknown))
                    }
                    else -> value
                }

            val root = recoverStatus(snapshot)
            val members = agents.mapValues { (_, member) ->
                if (member is JsonObject) recoverStatus(member) else member
            }
            if (root === snapshot && members == agents) return null
            val recoveredAgents = JsonObject(members)
            return JsonObject(root + ("agents" to recoveredAgents)).toString()
        }
    }

    @Query("""
        SELECT rowid AS rowKey, id, content FROM agent_messages
        WHERE rowid > :afterRowId AND role = 'TOOL' AND toolName = 'codex.agents'
          AND (content LIKE '%"running"%' OR content LIKE '%"active"%' OR content LIKE '%"pending%'
               OR content LIKE '%"inProgress"%' OR content LIKE '%"in_progress"%')
        ORDER BY rowid LIMIT 32
    """)
    suspend fun codexRecoveryPage(afterRowId: Long): List<CodexRecoveryRow>

    @Transaction
    suspend fun recoverInterruptedRuns(pattern: String, notice: String, marker: String, legacyMarker: String, toolText: String) {
        markPendingToolsInterrupted(marker, legacyMarker, toolText)
        // 子线程快照可能没有回合标记；只更新正文，保留插入顺序和真实时间。
        var afterRowId = 0L
        while (true) {
            val page = codexRecoveryPage(afterRowId)
            if (page.isEmpty()) break
            for (row in page) {
                val content = row.recoveredContent() ?: continue
                updateMessageContent(row.id, content)
            }
            afterRowId = page.last().rowKey
        }
        revealInterruptedRuns(pattern, notice)
        discardRunMarkers(pattern)
    }

    @Query("SELECT * FROM agent_messages WHERE content LIKE '%' || :query || '%' ORDER BY timestamp ASC")
    suspend fun searchMessages(query: String): List<AgentMessageEntity>

    /**
     * 跨会话搜索某工作区下的聊天记录：命中用户 / 助手正文，排除已压缩与内部摘要行。
     * [escapedQuery] 已由调用方转义 LIKE 通配符（`!` `%` `_`），配合 SQL 里的 ESCAPE '!'。
     */
    @Query(
        """
        SELECT m.id AS messageId,
               m.sessionId AS sessionId,
               s.title AS sessionTitle,
               s.workspacePath AS workspacePath,
               m.role AS role,
               m.content AS content,
               m.timestamp AS timestamp
        FROM agent_messages m
        JOIN chat_sessions s ON s.id = m.sessionId
        WHERE s.workspacePath = :workspacePath
          AND s.backendInstanceId IS NULL
          AND s.workspaceId IS NULL
          AND m.isCompacted = 0
          AND m.isContextSummary = 0
          AND m.isCompactionMarker = 0
          AND m.role IN ('USER', 'ASSISTANT')
          AND m.content LIKE '%' || :escapedQuery || '%' ESCAPE '!'
        ORDER BY m.timestamp DESC
        LIMIT :limit
        """
    )
    suspend fun searchInWorkspace(workspacePath: String, escapedQuery: String, limit: Int): List<ChatSearchMatch>

    /** 跨多个工作区搜索聊天记录，供「全部工作区」侧栏视图检索。 */
    @Query(
        """
        SELECT m.id AS messageId,
               m.sessionId AS sessionId,
               s.title AS sessionTitle,
               s.workspacePath AS workspacePath,
               m.role AS role,
               m.content AS content,
               m.timestamp AS timestamp
        FROM agent_messages m
        JOIN chat_sessions s ON s.id = m.sessionId
        WHERE s.workspacePath IN (:workspacePaths)
          AND s.backendInstanceId IS NULL
          AND s.workspaceId IS NULL
          AND m.isCompacted = 0
          AND m.isContextSummary = 0
          AND m.isCompactionMarker = 0
          AND m.role IN ('USER', 'ASSISTANT')
          AND m.content LIKE '%' || :escapedQuery || '%' ESCAPE '!'
        ORDER BY m.timestamp DESC
        LIMIT :limit
        """
    )
    suspend fun searchInWorkspaces(workspacePaths: List<String>, escapedQuery: String, limit: Int): List<ChatSearchMatch>

    /** 全库搜索所有工作区（含本地与离线远程历史）的聊天记录，供设置页「会话管理」使用。 */
    @Query(
        """
        SELECT m.id AS messageId,
               m.sessionId AS sessionId,
               s.title AS sessionTitle,
               s.workspacePath AS workspacePath,
               m.role AS role,
               m.content AS content,
               m.timestamp AS timestamp
        FROM agent_messages m
        JOIN chat_sessions s ON s.id = m.sessionId
        WHERE m.isCompacted = 0
          AND m.isContextSummary = 0
          AND m.isCompactionMarker = 0
          AND m.role IN ('USER', 'ASSISTANT')
          AND m.content LIKE '%' || :escapedQuery || '%' ESCAPE '!'
        ORDER BY m.timestamp DESC
        LIMIT :limit
        """
    )
    suspend fun searchAllWorkspaces(escapedQuery: String, limit: Int): List<ChatSearchMatch>

    /**
     * 当前后端可见工作区范围搜索：ref 精确匹配 + 同路径无歧义 legacy。
     * 结果带 ref 身份，供侧边栏命中后精准切区。
     */
    @Query(
        """
        SELECT m.id AS messageId,
               m.sessionId AS sessionId,
               s.title AS sessionTitle,
               s.workspacePath AS workspacePath,
               s.backendInstanceId AS backendInstanceId,
               s.workspaceId AS workspaceId,
               m.role AS role,
               m.content AS content,
               m.timestamp AS timestamp
        FROM agent_messages m
        JOIN chat_sessions s ON s.id = m.sessionId
        WHERE ((s.backendInstanceId = :backendInstanceId AND s.workspaceId IN (:workspaceIds))
            OR (s.backendInstanceId IS NULL AND s.workspaceId IS NULL AND s.workspacePath IN (:legacyPaths)
                AND NOT EXISTS (
                    SELECT 1 FROM chat_sessions bound
                    WHERE bound.workspacePath = s.workspacePath
                      AND (bound.backendInstanceId IS NOT NULL OR bound.workspaceId IS NOT NULL)
                      AND NOT (bound.backendInstanceId = :backendInstanceId AND bound.workspaceId IN (:workspaceIds))
                )))
          AND m.isCompacted = 0
          AND m.isContextSummary = 0
          AND m.isCompactionMarker = 0
          AND m.role IN ('USER', 'ASSISTANT')
          AND m.content LIKE '%' || :escapedQuery || '%' ESCAPE '!'
        ORDER BY m.timestamp DESC
        LIMIT :limit
        """
    )
    suspend fun searchInBackendWorkspaces(
        backendInstanceId: String,
        workspaceIds: List<String>,
        legacyPaths: List<String>,
        escapedQuery: String,
        limit: Int
    ): List<ScopedChatSearchMatch>

    /** 实时统计各会话的可见消息条数，供设置页「会话管理」列表展示。 */
    @Query(
        """
        SELECT sessionId, COUNT(*) AS messageCount
        FROM agent_messages
        WHERE isCompacted = 0
          AND isContextSummary = 0
          AND isCompactionMarker = 0
        GROUP BY sessionId
        """
    )
    fun getSessionMessageCountsFlow(): Flow<List<SessionMessageCount>>

    /** 指定会话中时间戳不早于 [timestamp] 的消息条数（含并列时间戳），供定位时确定所需分页上限。 */
    @Query("SELECT COUNT(*) FROM agent_messages WHERE sessionId = :sessionId AND timestamp >= :timestamp AND (toolName IS NULL OR toolName != 'codex.team.log')")
    suspend fun countMessagesFromTimestamp(sessionId: String, timestamp: Long): Int

    /**
     * 会话内全部用户消息的定位信息（按时间正序），供聊天区右侧导航条使用。
     *
     * 导航条要能跳到会话任意一轮，而 UI 侧消息是按条数分页加载的，只能用轻量投影
     * （id + timestamp + content）把全量轮次单独取出来，不把历史正文一并读进内存。
     * 排除后台通知与压缩锚点：它们同样是 USER 角色，但不是用户发出的内容。
     */
    @Query(
        """
        SELECT id, timestamp, content FROM agent_messages
        WHERE sessionId = :sessionId
          AND role = 'USER'
          AND isCompacted = 0
          AND isContextSummary = 0
          AND isCompactionMarker = 0
        ORDER BY timestamp ASC, id ASC
        """
    )
    fun getUserMessageAnchors(sessionId: String): Flow<List<UserMessageAnchor>>

    @Query("SELECT * FROM agent_messages ORDER BY timestamp ASC")
    suspend fun getAllOnce(): List<AgentMessageEntity>

    /** 分页读取（keyset：按 timestamp,id 字典序取 [limit] 条），供备份流式导出。 */
    @Query("SELECT * FROM agent_messages WHERE timestamp > :lastTimestamp OR (timestamp = :lastTimestamp AND id > :lastId) ORDER BY timestamp ASC, id ASC LIMIT :limit")
    suspend fun getPageAfter(lastTimestamp: Long, lastId: String, limit: Int): List<AgentMessageEntity>

    /** 按会话分页读取（keyset），供单会话备份流式导出。 */
    @Query("SELECT * FROM agent_messages WHERE sessionId = :sessionId AND (timestamp > :lastTimestamp OR (timestamp = :lastTimestamp AND id > :lastId)) ORDER BY timestamp ASC, id ASC LIMIT :limit")
    suspend fun getPageBySessionAfter(sessionId: String, lastTimestamp: Long, lastId: String, limit: Int): List<AgentMessageEntity>

    /**
     * 各会话消息正文占用的字节数（降序取前 [limit] 个），供存储空间页拆解「聊天记录」构成。
     *
     * `LENGTH(CAST(x AS BLOB))` 取的是 UTF-8 字节数——直接 `LENGTH(x)` 对文本返回字符数，中文会少算三分之二。
     * 只统计几个大字段，因此是估算值：不含索引、页对齐与 WAL 开销，必然小于数据库文件本身。
     */
    @Query(
        """
        SELECT m.sessionId AS sessionId,
               s.title AS title,
               COUNT(*) AS messageCount,
               SUM(
                   LENGTH(CAST(m.content AS BLOB))
                   + LENGTH(CAST(IFNULL(m.toolCallsJson, '') AS BLOB))
                   + LENGTH(CAST(IFNULL(m.toolArgs, '') AS BLOB))
                   + LENGTH(CAST(IFNULL(m.reasoning, '') AS BLOB))
                   + LENGTH(CAST(IFNULL(m.thinkingBlocksJson, '') AS BLOB))
                   + LENGTH(CAST(IFNULL(m.attachmentsJson, '') AS BLOB))
               ) AS bytes
        FROM agent_messages m
        LEFT JOIN chat_sessions s ON s.id = m.sessionId
        GROUP BY m.sessionId
        ORDER BY bytes DESC
        LIMIT :limit
        """
    )
    suspend fun sessionStorageUsage(limit: Int): List<SessionStorageUsage>
}

data class SessionActivityRow(
    val id: String,
    val role: String,
    val timestamp: Long,
    val toolName: String?,
    val preview: String,
    val hasAttachments: Boolean,
    val inputTokens: Int,
    val cachedInputTokens: Int,
    val outputTokens: Int,
    val ttfbMillis: Int?,
    val generationWindowMillis: Int?
)

/** 跨会话聊天记录搜索的命中投影（[AgentMessageDao.searchInWorkspace] 的投影）。 */
data class ChatSearchMatch(
    val messageId: String,
    val sessionId: String,
    val sessionTitle: String,
    val role: String,
    val content: String,
    val timestamp: Long,
    val workspacePath: String = ""
)

/** 带工作区身份的作用域搜索结果（侧边栏切区用）。 */
data class ScopedChatSearchMatch(
    val messageId: String,
    val sessionId: String,
    val sessionTitle: String,
    val role: String,
    val content: String,
    val timestamp: Long,
    val workspacePath: String,
    val backendInstanceId: String?,
    val workspaceId: String?
)

/** 单个会话的消息条数投影（[AgentMessageDao.getSessionMessageCountsFlow] 的投影）。 */
data class SessionMessageCount(
    val sessionId: String,
    val messageCount: Int
)

/** 导航条用的用户消息定位信息（[AgentMessageDao.getUserMessageAnchors] 的投影）。 */
data class UserMessageAnchor(
    val id: String,
    val timestamp: Long,
    val content: String
)

/** 单个会话的消息占用估算（[AgentMessageDao.sessionStorageUsage] 的投影）。 */
data class SessionStorageUsage(
    val sessionId: String,
    val title: String?,
    val messageCount: Int,
    val bytes: Long
)
