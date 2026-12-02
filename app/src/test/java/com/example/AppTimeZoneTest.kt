package com.example

import com.example.domain.activity.Activity
import com.example.domain.attendance.AttendanceRepository
import com.example.domain.common.AppTimeZone
import com.example.domain.scout.Scout
import com.example.presentation.activity.ActivityFormatters
import com.example.presentation.common.AppLocale
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Calendar
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppTimeZoneTest {

    private lateinit var originalTimeZone: TimeZone

    @Before
    fun setUp() {
        originalTimeZone = TimeZone.getDefault()
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTimeZone)
    }

    @Test
    fun `AppTimeZone pins Africa_Algiers regardless of device default timezone`() {
        assertEquals("Africa/Algiers", AppTimeZone.TIME_ZONE.id)
        assertEquals(ZoneId.of("Africa/Algiers"), AppTimeZone.ZONE_ID)

        // Material DatePicker returns UTC midnight timestamps. Under America/Los_Angeles (UTC-7/-8),
        // formatting with device default timezone would shift 2026-06-15T00:00Z backward to 2026/06/14.
        val utcMidnight = ZonedDateTime.of(2026, 6, 15, 0, 0, 0, 0, ZoneId.of("UTC"))
            .toInstant()
            .toEpochMilli()

        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        val formattedLa = AppTimeZone.newDateFormat("yyyy/MM/dd", AppLocale.AR_DZ).format(utcMidnight)
        val calLa = AppTimeZone.newCalendar(utcMidnight)

        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        val formattedTokyo = AppTimeZone.newDateFormat("yyyy/MM/dd", AppLocale.AR_DZ).format(utcMidnight)
        val calTokyo = AppTimeZone.newCalendar(utcMidnight)

        assertEquals("2026/06/15", formattedLa)
        assertEquals("2026/06/15", formattedTokyo)
        assertEquals(2026, calLa.get(Calendar.YEAR))
        assertEquals(Calendar.JUNE, calLa.get(Calendar.MONTH))
        assertEquals(15, calLa.get(Calendar.DAY_OF_MONTH))
        assertEquals(calLa.get(Calendar.DAY_OF_MONTH), calTokyo.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun `Activity and AttendanceRepository date helpers remain Algiers-pinned across timezones`() {
        // 2026-08-31 23:30 UTC is already 2026-09-01 00:30 in Africa/Algiers (new scouting season 2026/2027)
        val seasonBoundaryUtc = ZonedDateTime.of(2026, 8, 31, 23, 30, 0, 0, ZoneId.of("UTC"))
            .toInstant()
            .toEpochMilli()
        val expectedSeasonStart = ZonedDateTime.of(2026, 9, 1, 0, 0, 0, 0, AppTimeZone.ZONE_ID)
            .toInstant()
            .toEpochMilli()

        val startDay = ZonedDateTime.of(2026, 6, 15, 1, 0, 0, 0, AppTimeZone.ZONE_ID)
            .toInstant()
            .toEpochMilli()
        val sameAlgiersDayEvening = ZonedDateTime.of(2026, 6, 15, 22, 30, 0, 0, AppTimeZone.ZONE_ID)
            .toInstant()
            .toEpochMilli()
        val singleDayActivity = Activity(id = "a1", startDate = startDay, endDate = sameAlgiersDayEvening)

        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        val startLa = AttendanceRepository.defaultScoutingYearStart(seasonBoundaryUtc)
        val multiDayLa = singleDayActivity.isMultiDay()
        val formattedDateLa = ActivityFormatters.formatDate(startDay)
        val rangeLa = ActivityFormatters.formatDateRange(singleDayActivity)

        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        val startTokyo = AttendanceRepository.defaultScoutingYearStart(seasonBoundaryUtc)
        val multiDayTokyo = singleDayActivity.isMultiDay()
        val formattedDateTokyo = ActivityFormatters.formatDate(startDay)
        val rangeTokyo = ActivityFormatters.formatDateRange(singleDayActivity)

        assertEquals(expectedSeasonStart, startLa)
        assertEquals(expectedSeasonStart, startTokyo)
        assertFalse(multiDayLa)
        assertFalse(multiDayTokyo)
        assertEquals(formattedDateLa, formattedDateTokyo)
        assertEquals(rangeLa, rangeTokyo)

        val futureActivity = Activity(
            id = "a2",
            startDate = System.currentTimeMillis() + 86_400_000L * 7,
            endDate = System.currentTimeMillis() + 86_400_000L * 7
        )
        assertTrue(futureActivity.isUpcoming())

        val scout = Scout(
            id = "s1",
            birthDate = ZonedDateTime.of(2016, 1, 15, 0, 0, 0, 0, AppTimeZone.ZONE_ID).toInstant().toEpochMilli()
        )
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        val ageLa = scout.age
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        val ageTokyo = scout.age
        assertEquals(ageLa, ageTokyo)
    }

    @Test
    fun `toPickerMillis and fromPickerMillis convert accurately across negative, positive, and DST timezones`() {
        // 2026-06-15 00:30 in Africa/Algiers (UTC+1) is 2026-06-14 23:30 UTC.
        // Passing raw millis directly to Material3 DatePicker would highlight June 14;
        // toPickerMillis must produce 2026-06-15T00:00:00Z.
        val algiersEarlyMorning = ZonedDateTime.of(2026, 6, 15, 0, 30, 0, 0, AppTimeZone.ZONE_ID)
            .toInstant()
            .toEpochMilli()
        val expectedPickerUtc = ZonedDateTime.of(2026, 6, 15, 0, 0, 0, 0, ZoneId.of("UTC"))
            .toInstant()
            .toEpochMilli()

        val timezonesToTest = listOf(
            "America/Los_Angeles",
            "UTC",
            "Asia/Tokyo"
        )

        timezonesToTest.forEach { tzId ->
            TimeZone.setDefault(TimeZone.getTimeZone(tzId))

            val pickerMillis = AppTimeZone.toPickerMillis(algiersEarlyMorning)
            assertEquals("Failed toPickerMillis under $tzId", expectedPickerUtc, pickerMillis)

            val roundTripMidnight = AppTimeZone.fromPickerMillis(pickerMillis)
            val expectedAlgiersMidnight = ZonedDateTime.of(2026, 6, 15, 0, 0, 0, 0, AppTimeZone.ZONE_ID)
                .toInstant()
                .toEpochMilli()
            assertEquals("Failed fromPickerMillis midnight under $tzId", expectedAlgiersMidnight, roundTripMidnight)
            assertEquals("2026/06/15", AppTimeZone.newDateFormat("yyyy/MM/dd", AppLocale.AR_DZ).format(roundTripMidnight))

            // Preserving time-of-day across a date change (including US DST spring-forward date 2026-03-08)
            val refWithTime = ZonedDateTime.of(2026, 1, 10, 14, 25, 30, 0, AppTimeZone.ZONE_ID)
                .toInstant()
                .toEpochMilli()
            val dstDatePickerUtc = ZonedDateTime.of(2026, 3, 8, 0, 0, 0, 0, ZoneId.of("UTC"))
                .toInstant()
                .toEpochMilli()
            val preserved = AppTimeZone.fromPickerMillis(dstDatePickerUtc, keepTimeOfDayFrom = refWithTime)
            val expectedPreserved = ZonedDateTime.of(2026, 3, 8, 14, 25, 30, 0, AppTimeZone.ZONE_ID)
                .toInstant()
                .toEpochMilli()
            assertEquals("Failed keepTimeOfDayFrom on DST date under $tzId", expectedPreserved, preserved)
        }
    }
}
