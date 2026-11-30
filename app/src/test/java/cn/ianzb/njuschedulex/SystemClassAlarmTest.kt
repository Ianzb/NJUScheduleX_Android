// SPDX-License-Identifier: AGPL-3.0-only
package cn.ianzb.njuschedulex

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class SystemClassAlarmTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")

    @Test fun managedLabelsExcludeLegacyAndUserAlarmNames() {
        assertTrue(managedAlarmLabel.matches("NJUScheduleX-0123456789abcdef01234567"))
        assertFalse(managedAlarmLabel.matches("NJUScheduleX"))
        assertFalse(managedAlarmLabel.matches("NJUScheduleX · Morning class"))
        assertFalse(managedAlarmLabel.matches("NJUScheduleX-0123456789abcdef01234567-extra"))
    }

    @Test fun islandAvailabilityRecognizesXiaomiBrandsOnly() {
        assertTrue(isXiaomiDevice("Xiaomi", "Redmi"))
        assertTrue(isXiaomiDevice("unknown", "POCO"))
        assertFalse(isXiaomiDevice("Google", "Pixel"))
    }

    @Test fun permitsOnlyTheNextOccurrenceInTheClocksTimeZone() {
        val now = Instant.parse("2026-11-30T12:00:00Z")
        assertTrue(canTransferToClock(Instant.parse("2026-11-30T23:00:00Z"), now, shanghai))
        assertFalse(canTransferToClock(Instant.parse("2026-12-01T23:00:00Z"), now, shanghai))
        val beforeSameClockTime = Instant.parse("2026-11-29T22:00:00Z")
        assertFalse(canTransferToClock(Instant.parse("2026-11-30T23:00:00Z"), beforeSameClockTime, shanghai))
        assertTrue(canTransferToClock(Instant.parse("2026-11-29T23:00:00Z"), beforeSameClockTime, shanghai))
    }

    @Test fun submissionOpensExactlyTwelveHoursBeforeRinging() {
        val ringing = Instant.parse("2026-11-30T23:00:00Z")
        val submission = Instant.parse("2026-11-30T11:00:00Z")
        assertEquals(submission, systemAlarmSubmitAt(ringing))
        assertFalse(canSubmitSystemAlarm(ringing, submission.minusSeconds(1), shanghai))
        assertTrue(canSubmitSystemAlarm(ringing, submission, shanghai))
        assertTrue(canSubmitSystemAlarm(ringing, submission.plusSeconds(1), shanghai))
        assertFalse(canSubmitSystemAlarm(ringing, ringing.minusSeconds(15), shanghai))
    }

    @Test fun rejectsElapsedImminentAndAmbiguousTimes() {
        val now = Instant.parse("2026-11-30T11:59:45Z")
        assertFalse(canTransferToClock(Instant.parse("2026-11-30T12:00:00Z"), now, shanghai))
        assertFalse(canTransferToClock(Instant.parse("2026-11-30T11:59:00Z"), now, shanghai))
        val eastern = ZoneId.of("America/New_York")
        val beforeClockChange = Instant.parse("2026-11-01T04:00:00Z")
        assertFalse(canTransferToClock(Instant.parse("2026-11-01T05:30:00Z"), beforeClockChange, eastern))
        assertFalse(canTransferToClock(Instant.parse("2026-11-01T06:30:00Z"), beforeClockChange, eastern))
    }
}
