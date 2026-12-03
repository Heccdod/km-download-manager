@file:OptIn(ExperimentalTime::class)

package ir.amirab.downloader.queue

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@Serializable
enum class ScheduleMode {
    WEEKLY,
    ONCE,
}

@Serializable
data class ScheduleTimes(
    val daysOfWeek: Set<DayOfWeek>,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val enabledStartTime: Boolean,
    val enabledEndTime: Boolean,
    val scheduleMode: ScheduleMode = ScheduleMode.WEEKLY,
    val oneTimeDate: String? = null,
    val startOnAppBoot: Boolean = false,
) {
    init {
        require(daysOfWeek.isNotEmpty()) {
            "we have always have one day"
        }
    }

    companion object {
        fun default() = ScheduleTimes(
            daysOfWeek = DayOfWeek.entries.toSet(),
            startTime = LocalTime(2, 30),
            endTime = LocalTime(7, 30),
            enabledStartTime = false,
            enabledEndTime = false,
            scheduleMode = ScheduleMode.WEEKLY,
            oneTimeDate = null,
            startOnAppBoot = false,
        )
    }

    private fun containsThisDay(day: DayOfWeek): Boolean {
        return day in daysOfWeek
    }


    private fun getNearestDayOfWork(forTime: LocalTime, nowMs: Long = Clock.System.now().toEpochMilliseconds()): Int {
        val now = kotlin.time.Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(TimeZone.currentSystemDefault())
        var currentDay = now.dayOfWeek
        val currentTime = now.time
        var count = 0

        while (true) {
            if (containsThisDay(currentDay)) {
                if (count == 0) {
                    if (currentTime < forTime) {
                        return count // ==0 today
                    }
                    //else => today's start time has been passed so we don't want today
                    //we continue for tomorrow
                } else {
                    return count
                }
            }
            currentDay = currentDay.plus(1)
            count++
            if (count > 7) {
                error("there is a bug in our code stoping loop")
            }
        }

    }

    private fun isOvernightWindow(): Boolean {
        return enabledStartTime && enabledEndTime && endTime <= startTime
    }

    private fun resolveOnceTimeOrNull(
        targetTime: LocalTime,
        nowMs: Long,
        dayOffset: Int = 0,
    ): Long? {
        val dateStr = oneTimeDate?.trim().takeIf { !it.isNullOrEmpty() } ?: return null
        val parsedDate = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: return null
        val effectiveDate = if (dayOffset == 0) parsedDate else parsedDate.plus(dayOffset, DateTimeUnit.DAY)
        val targetMs = LocalDateTime(effectiveDate, targetTime)
            .toInstant(TimeZone.currentSystemDefault())
            .toEpochMilliseconds()
        return targetMs.takeIf { it > nowMs }
    }

    fun getNextStartEpochMillisOrNull(nowMs: Long = Clock.System.now().toEpochMilliseconds()): Long? {
        return when (scheduleMode) {
            ScheduleMode.WEEKLY -> getNearestTimeToStart(nowMs)
            ScheduleMode.ONCE -> resolveOnceTimeOrNull(startTime, nowMs)
        }
    }

    fun getNextStopEpochMillisOrNull(nowMs: Long = Clock.System.now().toEpochMilliseconds()): Long? {
        val overnightDayOffset = if (isOvernightWindow()) 1 else 0
        return when (scheduleMode) {
            ScheduleMode.WEEKLY -> getNearestTimeToStop(nowMs)
            ScheduleMode.ONCE -> resolveOnceTimeOrNull(endTime, nowMs, dayOffset = overnightDayOffset)
        }
    }

    fun getNearestTimeToStart(nowMs: Long = Clock.System.now().toEpochMilliseconds()): Long {
        val now = kotlin.time.Instant.fromEpochMilliseconds(nowMs)

        val nextTime = now
            .plus(
                getNearestDayOfWork(startTime, nowMs),
                DateTimeUnit.DAY,
                TimeZone.currentSystemDefault()
            )
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .let {
                LocalDateTime(it.date, startTime)
            }.toInstant(TimeZone.currentSystemDefault())
        return nextTime.toEpochMilliseconds()
    }

    fun getNearestTimeToStop(nowMs: Long = Clock.System.now().toEpochMilliseconds()): Long {
        val stopTime = this.endTime
        val tz = TimeZone.currentSystemDefault()
        val nowInstant = kotlin.time.Instant.fromEpochMilliseconds(nowMs)
        val today = nowInstant.toLocalDateTime(tz).date

        if (isOvernightWindow()) {
            // 跨午夜窗口：从昨天开始（可能今早才停止）到未来 7 天开始，取首个未到达的“次日 endTime”
            for (startOffset in -1..7) {
                val startDate = today.plus(startOffset, DateTimeUnit.DAY)
                if (containsThisDay(startDate.dayOfWeek)) {
                    val stopDate = startDate.plus(1, DateTimeUnit.DAY)
                    val stopMs = LocalDateTime(stopDate, stopTime).toInstant(tz).toEpochMilliseconds()
                    if (stopMs > nowMs) {
                        return stopMs
                    }
                }
            }
        }

        val nextTime = nowInstant
            .plus(
                getNearestDayOfWork(stopTime, nowMs),
                DateTimeUnit.DAY,
                tz
            )
            .toLocalDateTime(tz)
            .let {
                LocalDateTime(it.date, stopTime)
            }.toInstant(tz)
        return nextTime.toEpochMilliseconds()
    }
}

private fun DayOfWeek.plus(days: Int): DayOfWeek {
    val entries = DayOfWeek.entries
    val index = (entries.indexOf(this) + days) % entries.size
    return entries[index]
}
