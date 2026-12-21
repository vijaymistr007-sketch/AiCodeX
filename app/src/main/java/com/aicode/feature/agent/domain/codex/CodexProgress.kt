package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*

internal fun reviewTarget(argument: String) = buildJsonObject {
    val value = argument.substringAfter(' ', "").trim()
    when (argument.substringBefore(' ')) {
        "" -> put("type", "uncommittedChanges")
        "branch", "commit" -> {
            require(value.isNotEmpty()) { "请填写分支或提交 ID" }
            val branch = argument.startsWith("branch ")
            put("type", if (branch) "baseBranch" else "commit")
            put(if (branch) "branch" else "sha", value)
        }
        else -> {
            put("type", "custom")
            put("instructions", argument)
        }
    }
}

private fun JsonObject.progressField(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun hookProgress(params: JsonObject): Pair<String, String>? {
    val run = params["run"] as? JsonObject ?: return null
    val id = run.progressField("id").takeIf { it.isNotBlank() } ?: return null
    val status = when (val value = run.progressField("status")) {
        "running" -> "运行中"
        "completed" -> "已完成"
        "blocked" -> "已阻止"
        "stopped" -> "已停止"
        "failed" -> "失败"
        else -> value
    }
    return id to buildString {
        append("Hook · ${run.progressField("eventName")} · $status")
        run.progressField("durationMs").toLongOrNull()?.let { append(" · $it ms") }
        run.progressField("statusMessage").takeIf { it.isNotBlank() }?.let { append("\n$it") }
        for (value in (run["entries"] as? JsonArray).orEmpty()) {
            val entry = value as? JsonObject ?: continue
            val text = entry.progressField("text")
            if (text.isNotBlank()) append("\n[${entry.progressField("kind")}] $text")
        }
    }
}

internal fun codexPlan(params: JsonObject): String? {
    val plan = params["plan"] as? JsonArray ?: return null
    var completed = 0
    val items = buildJsonArray {
        plan.forEachIndexed { index, value ->
            val step = value as? JsonObject ?: return@forEachIndexed
            val status = step.progressField("status")
            if (status == "completed") completed++
            add(buildJsonObject {
                put("id", index.toString())
                put("order", index)
                put("subject", step.progressField("step"))
                put("status", if (status == "inProgress") "in_progress" else status)
            })
        }
    }
    return buildJsonObject {
        put("total", items.size)
        put("completed", completed)
        put("items", items)
    }.toString()
}

internal fun childErrorText(message: String): String {
    val rejected = "media URLs are not allowed in encrypted_content"
    return if (message.contains(rejected, ignoreCase = true)) rejected else codexDisplayText(message)
}

internal class CodexChildProgress(private val clock: () -> Long = System::currentTimeMillis) {
    data class Update(val threadId: String, val body: String, val failed: Boolean, val turnId: String = "")

    private class Child(val id: String, val startedAt: Long, val previousTurns: MutableSet<String> = mutableSetOf()) {
        var name = ""
        var status = "running"
        var error = ""
        var model = ""
        var endedAt = 0L
        var tokens = 0L
        var activity = ""
        var turn = ""
        var lastBody = ""
        val files = linkedSetOf<String>()
        val messages = linkedMapOf<String, String>()
        val items = linkedMapOf<String, CodexTeamItem>()

        fun end(status: String, now: Long) {
            if (endedAt == 0L) endedAt = now.coerceAtLeast(startedAt)
            this.status = status
        }

        fun setReportedModel(value: String) {
            if (value.isNotBlank()) model = codexDisplayText(value).take(160)
        }
    }

    private val children = mutableMapOf<String, Child>()
    private var observed: CodexEvent? = null
    private var observedParent = ""
    private val pending = linkedMapOf<String, CodexTeamLog>()
    private var retired: Update? = null

    fun takeRetired(): Update? = retired.also { retired = null }

    // observe 是唯一的聚合入口；即使快照未改变，也可能有待写入的日志。
    fun log(event: CodexEvent, parent: String): List<Pair<String, CodexTeamLog>> {
        if (observedParent != parent || observed != event) return emptyList()
        return drainLogs()
    }

    fun drainLogs(): List<Pair<String, CodexTeamLog>> {
        observed = null
        return pending.toList().also { pending.clear() }
    }

    fun observe(event: CodexEvent, parent: String): Update? {
        pending.clear()
        observed = null
        val item = when (event) {
            is CodexEvent.ItemStarted -> event.item
            is CodexEvent.ItemCompleted -> event.item
            is CodexEvent.Progress -> if (event.method == "item/fileChange/patchUpdated") event.params else null
            else -> null
        }
        val sender = when (event) {
            is CodexEvent.ThreadStarted -> {
                val owner = event.parentThreadId ?: return null
                if (owner != parent && owner !in children) return null
                event.threadId
            }
            is CodexEvent.TurnStarted -> event.threadId
            is CodexEvent.AgentMessageDelta -> event.threadId
            is CodexEvent.ReasoningDelta -> event.threadId
            is CodexEvent.ItemStarted -> event.threadId
            is CodexEvent.ItemCompleted -> event.threadId
            is CodexEvent.TurnCompleted -> event.threadId
            is CodexEvent.TurnFailed -> event.threadId
            is CodexEvent.TokenUsageUpdated -> event.threadId
            is CodexEvent.Progress -> if (item != null || event.method == "model/rerouted") event.threadId else return null
            else -> return null
        }
        val type = item?.teamText("type").orEmpty()
        if (event is CodexEvent.ItemCompleted) {
            val exchange = event.item
            val receiver = when {
                type == "subAgentActivity" && exchange.teamText("kind") == "interacted" &&
                    exchange.teamText("exchange").isNotBlank() -> exchange.teamText("agentThreadId")
                type == "collabAgentToolCall" && exchange.teamText("senderThreadId") == sender &&
                    exchange.teamText("status") == "completed" && exchange.teamText("tool") in setOf("sendMessage", "followupTask") ->
                    ((exchange["receiverThreadIds"] as? JsonArray)?.singleOrNull() as? JsonPrimitive)?.contentOrNull
                else -> null
            }
            if (receiver != null && (sender == parent) != (receiver == parent)) {
                val target = if (sender == parent) receiver else sender
                if (!validId(target)) return null
                val now = clock()
                val child = childForTurn(target, if (sender == parent) "" else event.turnId.orEmpty(), now, false) ?: return null
                val kind = if (sender == parent) "answer" else "question"
                val text = if (type == "subAgentActivity") exchange.teamText("exchange") else exchange.teamText("prompt")
                child.record(kind, exchange.teamText("id"), now) { update(codexConversationText(text)) }
                rememberLogs(event, parent)
                return null
            }
        }
        val activity = item?.takeIf { type == "subAgentActivity" || (type == "collabAgentToolCall" &&
            sender == parent && it.teamText("senderThreadId") == sender && it.teamText("tool") == "spawnAgent") }
        val id = when {
            activity == null -> sender
            type == "subAgentActivity" -> activity.teamText("agentThreadId")
            else -> ((activity["receiverThreadIds"] as? JsonArray)?.singleOrNull() as? JsonPrimitive)?.contentOrNull ?: return null
        }
        if (id == parent) {
            if (event is CodexEvent.TurnCompleted || event is CodexEvent.TurnFailed) {
                children.values.forEach { it.flushStreams() }
                rememberLogs(event, parent)
            }
            return null
        }
        if (!validId(id)) return null
        if (activity != null && type == "subAgentActivity" &&
            activity.teamText("kind") !in setOf("started", "interacted", "completed", "interrupted")) return null
        if (item != null && activity == null && type !in teamToolTypes &&
            type !in setOf("userMessage", "agentMessage", "reasoning", "reasoningSummary")) return null
        if (event is CodexEvent.ItemStarted && type in setOf("agentMessage", "reasoning", "reasoningSummary")) return null
        if (event is CodexEvent.TokenUsageUpdated) {
            val usage = event.total
            if (!usage.valid() || usage.inputTokens > Long.MAX_VALUE - usage.outputTokens) return null
        }
        val now = clock()
        // 派发通知带的是父回合 ID，首次子回合到达时才能给已有任务补上归属。
        val turn = if (activity != null) "" else when (event) {
            is CodexEvent.TurnStarted -> event.turnId
            is CodexEvent.AgentMessageDelta -> event.turnId
            is CodexEvent.ReasoningDelta -> event.turnId
            is CodexEvent.ItemStarted -> event.turnId
            is CodexEvent.ItemCompleted -> event.turnId
            is CodexEvent.TurnCompleted -> event.turnId
            is CodexEvent.TurnFailed -> event.turnId
            is CodexEvent.TokenUsageUpdated -> event.turnId
            is CodexEvent.Progress -> event.params.teamText("turnId")
            else -> null
        }.orEmpty()
        val child = childForTurn(id, turn, now, event is CodexEvent.TurnStarted) ?: return null
        when {
            activity != null -> child.observeActivity(activity, now)
            item != null -> child.observeItem(item, event is CodexEvent.ItemCompleted, now)
            event is CodexEvent.AgentMessageDelta -> child.record("message", event.itemId, now) { append(event, now) }
            event is CodexEvent.ReasoningDelta -> child.record("summary", event.itemId, now) { append(event, now) }
            event is CodexEvent.TokenUsageUpdated -> child.tokens = event.total.inputTokens + event.total.outputTokens
            event is CodexEvent.Progress -> child.setReportedModel(event.params.teamText("toModel"))
            event is CodexEvent.TurnCompleted -> {
                val items = event.turn?.get("items") as? JsonArray
                for (value in items.orEmpty().takeLast(128)) {
                    if (value is JsonObject) child.observeItem(value, true, now)
                }
                child.setReportedModel(event.turn?.teamText("model").orEmpty())
                if (child.status == "running") child.end("completed", now)
            }
            event is CodexEvent.TurnFailed -> {
                child.end(if (event.interrupted) "interrupted" else "failed", now)
                child.error = childErrorText(event.message)
            }
        }
        if (child.status != "running") child.flushStreams()
        if (event is CodexEvent.TurnFailed) child.record("error", event.turnId, now) { update(child.error) }
        rememberLogs(event, parent)
        if (pending.isEmpty() && (event is CodexEvent.AgentMessageDelta || event is CodexEvent.ReasoningDelta ||
                type == "reasoning" || type == "reasoningSummary")) return null
        return snapshot(child)
    }

    private fun childForTurn(id: String, turn: String, now: Long, started: Boolean): Child? {
        val child = children.getOrPut(id) { Child(id, now) }
        if (turn.isBlank() || turn == child.turn) return child
        if (!validId(turn) || turn in child.previousTurns) return null
        if (child.turn.isEmpty() && (!started || child.status == "running")) {
            child.turn = turn
            for ((key, item) in child.items) {
                item.last?.let { pending[key] = it.copy(turnId = turn) }
            }
            return child
        }
        if (!started && child.status == "running") return null
        child.flushStreams()
        if (child.status == "running" && child.turn.isNotEmpty()) {
            child.end("unknown", now)
            retired = snapshot(child)
        }
        child.previousTurns.add(child.turn)
        val next = Child(id, now, child.previousTurns)
        next.name = child.name
        next.model = child.model
        next.turn = turn
        children[id] = next
        return next
    }

    private fun rememberLogs(event: CodexEvent, parent: String) {
        if (pending.isNotEmpty()) {
            observed = event
            observedParent = parent
        }
    }

    private fun Child.observeActivity(item: JsonObject, now: Long) {
        val path = item.teamText("agentPath")
        if (path.isNotBlank()) name = codexDisplayText(path).substringAfterLast('/').take(120)
        if (model.isBlank()) setReportedModel(item.teamText("model"))
        when (val kind = item.teamText("kind").ifBlank { "started" }) {
            "started", "interacted" -> {
                val text = item.teamText("prompt").ifBlank { item.teamText("task") }
                    .ifBlank { item.teamText("message") }.ifBlank { item.teamText("text") }
                task(item.teamText("id").ifBlank { kind }, text, now)
            }
            // 父线程的 completed 只表示结束，不能覆盖子轮次的失败。
            "completed" -> if (status == "running") end("completed", now)
            "interrupted" -> if (status != "failed") end("interrupted", now)
        }
    }

    private fun validId(value: String) = value.length in 1..256 && value.none { it.isWhitespace() || it.isISOControl() }

    private fun Child.task(itemId: String, text: String, now: Long) {
        if (text.isBlank()) return
        val safe = codexDisplayText(text)
        if (items.values.lastOrNull { it.last?.kind == "task" }?.last?.text == safe) return
        record("task", itemId, now) { update(safe) }
    }

    private fun Child.observeItem(item: JsonObject, done: Boolean, now: Long) {
        val itemId = item.teamText("id")
        when (val type = item.teamText("type")) {
            "userMessage" -> task(itemId, item.teamBlocks("content").ifBlank { item.teamText("text") }, now)
            "agentMessage" -> {
                setReportedModel(item.teamText("model"))
                val text = item.teamText("text")
                if (text.trimStart().startsWith("@主代理") || text.trimStart().startsWith("@lead")) {
                    record("question", itemId, now) { finish(codexConversationText(text)) }
                } else {
                    record("message", itemId, now) { finish(text) }
                }
            }
            "reasoning", "reasoningSummary" -> record("summary", itemId, now) { finish(item.teamBlocks("summary")) }
            in teamToolTypes -> {
                val paths = if (type == "fileChange") item.teamPaths() else emptyList()
                for (path in paths) if (files.size < 24) files.add(path)
                record("tool", itemId, now) { tool(item, done, paths, now) }
            }
        }
    }

    private inline fun Child.record(kind: String, itemId: String, now: Long, applyEvent: CodexTeamItem.() -> CodexTeamLog?) {
        if (!validId(itemId)) return
        val prefix = "${id.length}:$id:"
        val provisional = "${prefix}0::$kind:$itemId"
        val key = if (provisional in items) provisional else "$prefix${turn.length}:$turn:$kind:$itemId"
        val item = items.getOrPut(key) { CodexTeamItem(id, kind, now) }
        if (items.size > 128) items.remove(items.keys.first())
        val log = item.applyEvent() ?: return
        publish(key, log)
    }

    private fun Child.publish(key: String, log: CodexTeamLog) {
        pending[key] = log.copy(turnId = turn)
        // 摘要有独立的显示开关，不能通过主聊天的 activity 或 message 旁路展示。
        when (log.kind) {
            "task" -> activity = log.text.take(240)
            "tool" -> activity = "${log.title} · ${log.text.substringBefore('\n')}".take(240)
            "message" -> {
                messages[key] = log.text
                if (messages.size > 32) messages.remove(messages.keys.first())
            }
        }
    }

    private fun Child.flushStreams() {
        for ((key, item) in items) {
            if (item.kind == "message" || item.kind == "summary") item.finish()?.let { publish(key, it) }
        }
    }

    fun finish(): List<Update> = children.values.mapNotNull { child ->
        if (child.status != "running" || child.lastBody.isEmpty()) return@mapNotNull null
        child.flushStreams()
        child.end("unknown", clock())
        snapshot(child)
    }

    private fun snapshot(child: Child): Update? {
        val output = (child.messages.values.joinToString("\n") + "\n" + child.error).trim().takeLast(22_000)
        val body = buildJsonObject {
            put("tool", child.name.ifBlank { "Codex" })
            put("status", child.status)
            putJsonObject("agents") {
                putJsonObject(child.id) {
                    put("turnId", child.turn)
                    put("name", child.name)
                    put("status", child.status)
                    put("message", output)
                    put("model", child.model)
                    put("startedAt", child.startedAt)
                    put("endedAt", child.endedAt)
                    put("tokens", child.tokens)
                    putJsonArray("files") { child.files.forEach { add(it) } }
                    put("activity", child.activity)
                }
            }
        }.toString()
        if (body == child.lastBody) return null
        child.lastBody = body
        return Update(child.id, body, child.status == "failed", child.turn)
    }
}

internal fun agentProgress(item: JsonObject): String {
    val states = item["agentsStates"] as? JsonObject
    val ids = linkedSetOf<String>()
    (item["receiverThreadIds"] as? JsonArray)?.forEach {
        (it as? JsonPrimitive)?.contentOrNull?.let(ids::add)
    }
    if (item["receiverThreadIds"] == null) states?.keys?.let(ids::addAll)
    return buildJsonObject {
        put("tool", item.progressField("tool"))
        put("status", item.progressField("status"))
        putJsonObject("agents") {
            for (id in ids) {
                if (id.isBlank()) continue
                val state = states?.get(id) as? JsonObject
                putJsonObject(id) {
                    state?.teamText("turnId")?.takeIf { it.isNotBlank() }?.let { put("turnId", it) }
                    put("status", state?.progressField("status").orEmpty())
                    put("message", codexDisplayText(state?.progressField("message").orEmpty()))
                }
            }
        }
    }.toString()
}
