package com.aicode.feature.agent.presentation.component

import androidx.lifecycle.ViewModel
import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal data class TokenPeriods(val today: Long, val week: Long, val month: Long)

@HiltViewModel
internal class TokenPeriodViewModel @Inject constructor(
    private val records: LlmCallRecordDao,
    private val messages: AgentMessageDao
) : ViewModel() {
    fun sessionUsage(id: String, running: Boolean) = combine(
        messages.observeSessionActivity(id)
            .map { sessionActivity(it.asSequence(), running) }
            .distinctUntilChanged(),
        records.sessionTotals(id)
    ) { activity, calls -> SessionUsage(activity, calls) }
        .flowOn(Dispatchers.Default)

    @OptIn(ExperimentalCoroutinesApi::class)
    val totals = flow {
        while (true) {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            emit(today to zone)
            val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            delay((midnight - System.currentTimeMillis()).coerceIn(1L, 60_000L))
        }
    }.distinctUntilChanged().flatMapLatest { (today, zone) ->
        fun summary(date: LocalDate) = records.getSummary(date.atStartOfDay(zone).toInstant().toEpochMilli())
        combine(
            summary(today),
            summary(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))),
            summary(today.withDayOfMonth(1))
        ) { day, week, month ->
            TokenPeriods(
                day.inputTokens + day.outputTokens,
                week.inputTokens + week.outputTokens,
                month.inputTokens + month.outputTokens
            )
        }
    }
}
