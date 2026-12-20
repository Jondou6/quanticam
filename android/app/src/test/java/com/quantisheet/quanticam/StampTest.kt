package com.quantisheet.quanticam

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.Locale

class StampTest {
    private val at = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 20, 16, 51, 7) }.time

    @Test fun defaultIsWrittenDateAnd12HourTimeWithSeconds() =
        assertEquals(listOf("Dec 20, 2026   4:51:07 PM"), Stamp().lines(at, locale = Locale.US))

    @Test fun clock24WithoutSeconds() =
        assertEquals(listOf("2026-12-20   16:51"), Stamp(clock24 = true, seconds = false, dateStyle = DateStyle.ISO).lines(at, locale = Locale.US))

    @Test fun everyDateStyleMatchesItsSample() = DateStyle.entries.forEach {
        assertEquals(it.sample, Stamp(time = false, dateStyle = it).lines(at, locale = Locale.US).single())
    }

    @Test fun weekdayAndNoteGoOnTheirOwnLine() =
        assertEquals(listOf("Site 4, north wall", "Sun, 12/20/2026   4:51 PM"), Stamp(weekday = true, seconds = false, dateStyle = DateStyle.US, note = "  Site 4, north wall ").lines(at, locale = Locale.US))

    @Test fun offMeansNothing() = assertEquals(emptyList<String>(), Stamp(on = false, note = "x").lines(at, locale = Locale.US))

    @Test fun timeOnly() = assertEquals(listOf("4:51:07 PM"), Stamp(date = false).lines(at, locale = Locale.US))

    private val here = Place(37.422, -122.084, "1600 Amphitheatre Pkwy, Mountain View, CA")

    @Test fun locationGoesAboveTheDate() = assertEquals(
        listOf("1600 Amphitheatre Pkwy, Mountain View, CA", "37.42200° N, 122.08400° W", "Dec 20, 2026   4:51:07 PM"),
        Stamp(location = true).lines(at, here, Locale.US),
    )

    @Test fun addressOnly() = assertEquals(listOf("1600 Amphitheatre Pkwy, Mountain View, CA", "4:51:07 PM"), Stamp(location = true, coords = false, date = false).lines(at, here, Locale.US))

    @Test fun coordinatesWhenNoAddressIsKnown() = assertEquals(listOf("33.86880° S, 151.20930° E", "4:51:07 PM"), Stamp(location = true, coords = false, date = false).lines(at, Place(-33.8688, 151.2093), Locale.US))

    @Test fun locationOffShowsNoPlace() = assertEquals(listOf("4:51:07 PM"), Stamp(date = false).lines(at, here, Locale.US))
}
