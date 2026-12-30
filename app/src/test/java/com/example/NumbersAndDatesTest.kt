package com.example

import com.example.data.model.ReadyDateUtil
import com.example.ui.components.decimalInput
import com.example.ui.components.numberText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

/** What is typed in forms and chosen in the date picker, whatever the phone's language and time zone. */
class NumbersAndDatesTest {
    @Test
    fun `numbers can be typed with a comma`() {
        assertEquals("1.5", decimalInput("1,5"))
        assertEquals("1234.5", decimalInput("1,234.5"))
        assertEquals("1234.5", decimalInput("1.234,5"))
        assertEquals("12", decimalInput("-12 kg"))
        assertEquals("-12.5", decimalInput("-12,5", signed = true))
    }

    @Test
    fun `a form shows the number that is kept`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.CANADA_FRENCH)
            for (n in listOf(0.25, 81.65, 3.0, 1234567.891, 0.00001, 0.0)) assertEquals(n, decimalInput(numberText(n)).toDouble(), 0.0)
            assertEquals("3", numberText(3.0))
            assertEquals("", numberText(null))
        } finally { Locale.setDefault(before) }
    }

    @Test
    fun `the day chosen is the day kept`() {
        val before = TimeZone.getDefault()
        try {
            for (zone in listOf("America/Montreal", "UTC", "Pacific/Auckland")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                assertEquals(1767139200000L, ReadyDateUtil.pickerMillis("2025-12-31"))
                assertEquals("2025-12-31", ReadyDateUtil.pickerDate(1767139200000L))
            }
            assertNull(ReadyDateUtil.pickerMillis("soon"))
            assertNull(ReadyDateUtil.pickerMillis(null))
        } finally { TimeZone.setDefault(before) }
    }
}
