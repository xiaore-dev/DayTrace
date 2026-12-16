package org.daytrace.android

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class LocalTimestampFormatterTest {
    @Test
    fun includesLocalUtcOffsetInDisplayedTime() {
        assertEquals(
            "1970-01-01 08:00:00.000 +08:00",
            LocalTimestampFormatter.format(0, TimeZone.getTimeZone("GMT+08:00")),
        )
    }

    @Test
    fun representsUtcWithAnExplicitZuluOffset() {
        assertEquals(
            "1970-01-01 00:00:00.000 Z",
            LocalTimestampFormatter.format(0, TimeZone.getTimeZone("UTC")),
        )
    }
}
