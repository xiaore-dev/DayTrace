package org.daytrace.android

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Formats epoch timestamps in the device display zone and includes the UTC offset. */
internal object LocalTimestampFormatter {
    fun format(epochMs: Long, timeZone: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS XXX", Locale.ROOT).apply {
            this.timeZone = timeZone
        }.format(Date(epochMs))
}
