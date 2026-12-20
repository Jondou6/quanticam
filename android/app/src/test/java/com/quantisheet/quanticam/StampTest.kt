package com.quantisheet.quanticam

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.Locale

class StampTest {
    private val at = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 20, 16, 51, 7) }.time

    @Test fun defaultIsWrittenDateAnd12HourTimeWithSeconds() =
        assertEquals(listOf("Dec 20, 2026   4:51:07 PM"), Stamp().lines(at, Locale.US))

    @Test fun clock24WithoutSeconds() =
        assertEquals(listOf("2026-12-20   16:51"), Stamp(clock24 = true, seconds = false, dateStyle = DateStyle.ISO).lines(at, Locale.US))

    @Test fun everyDateStyleMatchesItsSample() = DateStyle.entries.forEach {
        assertEquals(it.sample, Stamp(time = false, dateStyle = it).lines(at, Locale.US).single())
    }

    @Test fun weekdayAndNoteGoOnTheirOwnLine() =
        assertEquals(listOf("Site 4, north wall", "Sun, 12/20/2026   4:51 PM"), Stamp(weekday = true, seconds = false, dateStyle = DateStyle.US, note = "  Site 4, north wall ").lines(at, Locale.US))

    @Test fun offMeansNothing() = assertEquals(emptyList<String>(), Stamp(on = false, note = "x").lines(at, Locale.US))

    @Test fun timeOnly() = assertEquals(listOf("4:51:07 PM"), Stamp(date = false).lines(at, Locale.US))
}
