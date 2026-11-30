package cn.ianzb.njuschedulex

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class FirstWeekPickerTest {
    @Test fun usesMondayOfTheLocalWeek() {
        val sunday = LocalDate.parse("2026-11-29")
        assertEquals(LocalDate.parse("2026-11-23"), firstMondayForWeek(sunday, 1))
        assertEquals(LocalDate.parse("2026-11-09"), firstMondayForWeek(sunday, 3))
    }

    @Test fun supportsWeeksAcrossCalendarYears() {
        val monday = LocalDate.parse("2027-01-04")
        assertEquals(LocalDate.parse("2026-12-21"), firstMondayForWeek(monday, 3))
        assertEquals(LocalDate.parse("2026-01-05"), firstMondayForWeek(monday, 53))
    }
}
