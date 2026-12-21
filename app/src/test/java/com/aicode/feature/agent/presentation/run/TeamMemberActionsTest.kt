package com.aicode.feature.agent.presentation.run

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TeamMemberActionsTest {
    private val member = "group" to "worker"

    @Test fun leavingPageOrOpeningApprovalDoesNotCancelStop() = runTest {
        val actions = TeamMemberActions(this)
        val page = launch { actions.entries.collect() }
        val ack = CompletableDeferred<Unit>()
        var calls = 0
        actions.draft(member, "unsent")
        actions.submit(member, "turn", stop = true) {
            calls++
            ack.await()
            MemberDelivery.StopRequested
        }
        runCurrent()
        page.cancelAndJoin()
        actions.submit(member, "turn", stop = true) { error("duplicate stop") }
        assertTrue(actions.entries.value.getValue(member).busy)
        ack.complete(Unit)
        runCurrent()
        assertEquals(1, calls)
        val state = actions.entries.value.getValue(member)
        assertEquals(MemberDelivery.StopRequested, state.delivery)
        assertEquals("unsent", state.draft)
    }

    @Test fun missingConfirmationKeepsDraftAndBlocksAnAccidentalRetry() = runTest {
        val actions = TeamMemberActions(this)
        actions.draft(member, "test")
        actions.submit(member, "turn", false) { error("disconnected") }
        runCurrent()
        actions.submit(member, "turn", false) { throw AssertionError("unconfirmed request sent twice") }
        runCurrent()
        assertEquals(MemberActionState("test", "turn", MemberDelivery.Unconfirmed), actions.entries.value[member])
        actions.clearNotice(member)
        actions.submit(member, "turn", false) { MemberDelivery.DeliveredWithoutLog }
        runCurrent()
        assertEquals(MemberActionState("", "turn", MemberDelivery.DeliveredWithoutLog), actions.entries.value[member])
    }

    @Test fun lateAckDoesNotClearEditedDraftOrOtherMembers() = runTest {
        val actions = TeamMemberActions(this)
        val other = "other" to "worker"
        val sibling = "group" to "another"
        actions.draft(member, "first")
        actions.draft(other, "second")
        actions.draft(sibling, "third")
        actions.submit(member, "turn", false) {
            assertEquals("first", it)
            MemberDelivery.Delivered
        }
        actions.draft(member, "new draft")
        runCurrent()
        assertEquals("new draft", actions.entries.value.getValue(member).draft)
        assertEquals("third", actions.entries.value.getValue(sibling).draft)
        actions.forget("group")
        assertEquals(mapOf(other to MemberActionState("second")), actions.entries.value)
    }

    @Test fun eachParentAndChildTurnKeepsItsOwnReport() {
        val reports = TeamReportIds("first")
        val initial = reports.id("worker", "")
        assertEquals(initial, reports.id("worker", "one"))
        val next = reports.id("worker", "two")
        assertNotEquals(initial, next)
        assertEquals(initial, reports.id("worker", "one"))
        assertNotEquals(next, reports.id("other", "two"))
        assertNotEquals(initial, TeamReportIds("second").id("worker", "one"))
        assertTrue(next.endsWith("_turn"))
    }
}
