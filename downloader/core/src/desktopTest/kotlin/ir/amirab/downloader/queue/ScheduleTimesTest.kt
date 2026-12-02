package ir.amirab.downloader.queue

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class ScheduleTimesTest {

    @Test
    fun onceModeFutureAndExpiredResolution() {
        val tz = TimeZone.currentSystemDefault()
        val nowMs = LocalDateTime(2026, 12, 2, 10, 0).toInstant(tz).toEpochMilliseconds()

        val futureSchedule = ScheduleTimes(
            daysOfWeek = DayOfWeek.entries.toSet(),
            startTime = LocalTime(23, 0),
            endTime = LocalTime(23, 30),
            enabledStartTime = true,
            enabledEndTime = true,
            scheduleMode = ScheduleMode.ONCE,
            oneTimeDate = "2026-12-03",
        )
        val expectedStart = LocalDateTime(2026, 12, 3, 23, 0).toInstant(tz).toEpochMilliseconds()
        val expectedStop = LocalDateTime(2026, 12, 3, 23, 30).toInstant(tz).toEpochMilliseconds()
        assertEquals(expectedStart, futureSchedule.getNextStartEpochMillisOrNull(nowMs))
        assertEquals(expectedStop, futureSchedule.getNextStopEpochMillisOrNull(nowMs))

        val expiredSchedule = futureSchedule.copy(oneTimeDate = "2026-12-02", startTime = LocalTime(9, 0))
        assertNull(expiredSchedule.getNextStartEpochMillisOrNull(nowMs))
    }

    @Test
    fun weeklyModeAlwaysFindsNextOccurrence() {
        val tz = TimeZone.currentSystemDefault()
        val nowMs = LocalDateTime(2026, 12, 2, 22, 0).toInstant(tz).toEpochMilliseconds()
        val weekly = ScheduleTimes(
            daysOfWeek = setOf(DayOfWeek.THURSDAY),
            startTime = LocalTime(8, 0),
            endTime = LocalTime(12, 0),
            enabledStartTime = true,
            enabledEndTime = true,
            scheduleMode = ScheduleMode.WEEKLY,
        )
        val nextStart = weekly.getNextStartEpochMillisOrNull(nowMs)
        assertNotNull(nextStart)
        assertTrue(nextStart > nowMs)
    }

    @Test
    fun legacyJsonBackwardCompatibility() {
        val legacyJson = """
            {
              "daysOfWeek": ["MONDAY", "FRIDAY"],
              "startTime": "02:30:00",
              "endTime": "07:30:00",
              "enabledStartTime": true,
              "enabledEndTime": false
            }
        """.trimIndent()
        val json = Json { ignoreUnknownKeys = true }
        val decoded = json.decodeFromString<ScheduleTimes>(legacyJson)
        assertEquals(ScheduleMode.WEEKLY, decoded.scheduleMode)
        assertNull(decoded.oneTimeDate)
        assertFalse(decoded.startOnAppBoot)
    }
}
