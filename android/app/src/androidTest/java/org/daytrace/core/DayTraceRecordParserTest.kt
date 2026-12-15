package org.daytrace.core

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DayTraceRecordParserTest {
    private val assets get() = InstrumentationRegistry.getInstrumentation().context.assets

    @Test
    fun allSharedFixturesDecodeAndOnlyTheUnboundedTailIsIncomplete() {
        val names = assets.list("")!!.filter { it.endsWith(".jsonl") }
        assertTrue("expected shared JSONL fixtures in test assets", names.size >= 13)

        names.forEach { name ->
            val lines = physicalLines(assets.open(name).use { it.readBytes() })
            lines.forEachIndexed { index, line ->
                val result = DayTraceRecordParser.parseLine(line)
                val expectedIncompleteTail = name == "unbounded-gap.jsonl" && index == lines.lastIndex
                if (expectedIncompleteTail) {
                    assertEquals("$name line ${index + 1}", "incomplete_line", result.issue?.code)
                } else {
                    assertTrue("$name line ${index + 1}: ${result.issue}", result.isSuccess)
                }
            }
        }
    }

    @Test
    fun legacyRowsRemainLegacyAndAreNotPromotedToSchemaOne() {
        val lines = physicalLines(assets.open("legacy-only.jsonl").use { it.readBytes() })
        lines.forEach { line ->
            val result = DayTraceRecordParser.parseLine(line)
            assertTrue(result.event is LegacyActivityEvent)
        }
    }

    @Test
    fun duplicateKeysAreInvalidJsonAndUnknownIntegerSchemaIsReported() {
        val duplicate = """{"schema_version":1,"schema_version":1}""".toByteArray() + byteArrayOf('\n'.code.toByte())
        assertEquals("invalid_json", DayTraceRecordParser.parseLine(duplicate).issue?.code)

        val firstActiveLine = physicalLines(assets.open("active-idle.jsonl").use { it.readBytes() })[0]
        val unknownSchema = String(firstActiveLine, Charsets.UTF_8)
            .replace("\"schema_version\":1", "\"schema_version\":2")
            .toByteArray()
        assertEquals("unknown_schema", DayTraceRecordParser.parseLine(unknownSchema).issue?.code)
    }

    @Test
    fun corruptFieldsReturnSafeDiagnosticsWithoutEchoingInput() {
        val firstRecord = String(
            physicalLines(assets.open("active-idle.jsonl").use { it.readBytes() })[0],
            Charsets.UTF_8,
        )
        val badElapsed = firstRecord.replace("\"elapsed_ms\":0", "\"elapsed_ms\":-1").toByteArray()
        val result = DayTraceRecordParser.parseLine(badElapsed)

        assertEquals("invalid_fields", result.issue?.code)
        assertNotNull(result.issue?.runId)
        assertEquals(1L, result.issue?.sequence)
        assertTrue(result.issue.toString().length < 100)
    }

    @Test
    fun schemaOneFieldBoundariesMatchThePythonRecordContract() {
        val invalidCases = listOf<(JSONObject) -> Unit>(
            { it.put("sequence", true) },
            { it.put("run_id", "bad") },
            { it.put("elapsed_ms", -1) },
            { it.put("observed_at", "2026-01-01T00:00:00Z") },
            { it.put("source", "window") },
            { it.put("title", "synthetic") },
            { it.put("state", "awake") },
            { it.put("state", JSONObject.NULL) },
            { it.put("current", false) },
            { it.put("extra", "synthetic") },
        )

        invalidCases.forEachIndexed { index, mutate ->
            val row = validScreenSnapshot()
            mutate(row)
            val result = DayTraceRecordParser.parseLine(jsonLine(row))
            assertEquals("case $index", "invalid_fields", result.issue?.code)
        }
    }

    @Test
    fun unknownEventAndInvalidPhysicalJsonHaveStableErrorCodes() {
        val unknownEvent = validScreenSnapshot().put("event_type", "window_added")
        assertEquals("unknown_event", DayTraceRecordParser.parseLine(jsonLine(unknownEvent)).issue?.code)
        assertEquals("incomplete_line", DayTraceRecordParser.parseLine(validScreenSnapshot().toString().toByteArray()).issue?.code)
        assertEquals("invalid_json", DayTraceRecordParser.parseLine(byteArrayOf(0xff.toByte(), '\n'.code.toByte())).issue?.code)
        assertEquals("invalid_fields", DayTraceRecordParser.parseLine("[]\n".toByteArray()).issue?.code)
        val withBom = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + jsonLine(validScreenSnapshot())
        assertEquals("invalid_json", DayTraceRecordParser.parseLine(withBom).issue?.code)
    }

    @Test
    fun metadataUsesCodePointLengthsAndRejectsNulOrUnpairedSurrogates() {
        val validUnicode = validScreenSnapshot()
            .put("source", "window")
            .put("state", "present")
            .put("current", true)
            .put("app", "😀")
        assertTrue(DayTraceRecordParser.parseLine(jsonLine(validUnicode)).isSuccess)

        val tooLong = validUnicode.put("app", "😀".repeat(257))
        assertEquals("invalid_fields", DayTraceRecordParser.parseLine(jsonLine(tooLong)).issue?.code)

        val nul = validUnicode.put("app", "bad\u0000app")
        assertEquals("invalid_fields", DayTraceRecordParser.parseLine(jsonLine(nul)).issue?.code)

        val encodedLoneSurrogate = validUnicode.toString().replace("😀", "\\" + "uD800")
        val loneSurrogateLine = (encodedLoneSurrogate + "\n").toByteArray(Charsets.UTF_8)
        assertEquals("invalid_fields", DayTraceRecordParser.parseLine(loneSurrogateLine).issue?.code)
    }

    private fun validScreenSnapshot() = JSONObject()
        .put("schema_version", 1)
        .put("timestamp", "2026-01-01T00:00:00.000Z")
        .put("event_type", "source_snapshot")
        .put("app", "")
        .put("title", "")
        .put("run_id", "11111111-1111-4111-8111-111111111111")
        .put("sequence", 2)
        .put("observed_at", "2026-01-01T00:00:00.000Z")
        .put("elapsed_ms", 4)
        .put("source", "screen")
        .put("state", "locked")

    private fun jsonLine(record: JSONObject) =
        (record.toString() + "\n").toByteArray(Charsets.UTF_8)

    private fun physicalLines(bytes: ByteArray): List<ByteArray> {
        val lines = mutableListOf<ByteArray>()
        var start = 0
        bytes.forEachIndexed { index, byte ->
            if (byte == '\n'.code.toByte()) {
                lines += bytes.copyOfRange(start, index + 1)
                start = index + 1
            }
        }
        if (start < bytes.size) lines += bytes.copyOfRange(start, bytes.size)
        return lines
    }
}
