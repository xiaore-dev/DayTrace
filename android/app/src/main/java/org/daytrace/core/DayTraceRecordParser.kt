package org.daytrace.core

import android.util.JsonReader
import android.util.JsonToken
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID

sealed interface ParsedDayTraceEvent

data class LegacyActivityEvent(
    val timestamp: String,
    val eventType: String,
    val app: String,
    val title: String,
) : ParsedDayTraceEvent

data class Schema1EventRecord(
    val timestamp: String,
    val eventType: String,
    val app: String,
    val title: String,
    val runId: String,
    val sequence: Long,
    val observedAt: String,
    val elapsedMs: Long,
    val source: String,
    val state: String? = null,
    val current: Boolean? = null,
    val onLoad: Boolean? = null,
) : ParsedDayTraceEvent

data class RecordIssue(
    val code: String,
    val runId: String? = null,
    val sequence: Long? = null,
)

data class RecordParseResult(
    val event: ParsedDayTraceEvent? = null,
    val issue: RecordIssue? = null,
) {
    val isSuccess: Boolean get() = event != null
}

/** Strict v0.0.4 schema 1 line decoder; it does not classify events or replay runs. */
object DayTraceRecordParser {
    private sealed interface JsonValue {
        data class Text(val value: String) : JsonValue
        data class NumberToken(val value: String) : JsonValue
        data class BooleanValue(val value: Boolean) : JsonValue
        data object NullValue : JsonValue
        data object NestedValue : JsonValue
    }

    private class JsonLineException : Exception()

    fun parseLine(lineBytes: ByteArray): RecordParseResult {
        if (lineBytes.isEmpty() || lineBytes.last() != '\n'.code.toByte()) {
            return RecordParseResult(issue = RecordIssue("incomplete_line"))
        }
        val fields = try {
            decodeObject(lineBytes)
        } catch (_: Exception) {
            return RecordParseResult(issue = RecordIssue("invalid_json"))
        } ?: return RecordParseResult(issue = RecordIssue("invalid_fields"))

        if (fields["schema_version"] == null) return parseLegacy(fields)
        val runId = safeRunId(fields["run_id"])
        val sequence = positiveLong(fields["sequence"])
        val schemaVersion = integer(fields["schema_version"])
            ?: return RecordParseResult(issue = RecordIssue("invalid_fields", runId, sequence))
        if (schemaVersion != 1L) {
            return RecordParseResult(issue = RecordIssue("unknown_schema", runId, sequence))
        }
        return parseSchema1(fields, runId, sequence)
    }

    private fun decodeObject(bytes: ByteArray): Map<String, JsonValue>? {
        val text = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
        if (text.startsWith('\uFEFF')) throw JsonLineException()
        val reader = JsonReader(InputStreamReader(ByteArrayInputStream(text.toByteArray(StandardCharsets.UTF_8))))
        reader.isLenient = false
        reader.use {
            if (it.peek() != JsonToken.BEGIN_OBJECT) {
                it.skipValue()
                if (it.peek() != JsonToken.END_DOCUMENT) throw JsonLineException()
                return null
            }
            val fields = linkedMapOf<String, JsonValue>()
            it.beginObject()
            while (it.hasNext()) {
                val name = it.nextName()
                if (name in fields) throw JsonLineException()
                fields[name] = when (it.peek()) {
                    JsonToken.STRING -> JsonValue.Text(it.nextString())
                    JsonToken.NUMBER -> JsonValue.NumberToken(it.nextString())
                    JsonToken.BOOLEAN -> JsonValue.BooleanValue(it.nextBoolean())
                    JsonToken.NULL -> {
                        it.nextNull()
                        JsonValue.NullValue
                    }
                    JsonToken.BEGIN_ARRAY, JsonToken.BEGIN_OBJECT -> {
                        it.skipValue()
                        JsonValue.NestedValue
                    }
                    else -> throw JsonLineException()
                }
            }
            it.endObject()
            if (it.peek() != JsonToken.END_DOCUMENT) throw JsonLineException()
            return fields
        }
    }

    private fun parseLegacy(fields: Map<String, JsonValue>): RecordParseResult {
        if (!hasExactKeys(fields, LEGACY_KEYS)) return invalid(fields)
        val timestamp = text(fields, "timestamp") ?: return invalid(fields)
        val eventType = text(fields, "event_type") ?: return invalid(fields)
        val app = text(fields, "app") ?: return invalid(fields)
        val title = text(fields, "title") ?: return invalid(fields)
        if (eventType !in BUSINESS_EVENT_TYPES) return invalid(fields, "unknown_event")
        if (!validUtcTimestamp(timestamp) || !validMetadata(app, title, eventType in WINDOW_EVENT_TYPES)) {
            return invalid(fields)
        }
        return RecordParseResult(
            event = LegacyActivityEvent(
                timestamp = timestamp.removeSuffix("+00:00").let { if (timestamp.endsWith("+00:00")) "${it}Z" else it },
                eventType = eventType,
                app = app,
                title = title,
            ),
        )
    }

    private fun parseSchema1(
        fields: Map<String, JsonValue>,
        safeRunId: String?,
        safeSequence: Long?,
    ): RecordParseResult {
        if (!hasExactKeys(fields, RECORD_REQUIRED_KEYS, RECORD_OPTIONAL_KEYS)) {
            return invalid(fields, runId = safeRunId, sequence = safeSequence)
        }
        if (fields.values.any { it == JsonValue.NullValue || it == JsonValue.NestedValue }) {
            return invalid(fields, runId = safeRunId, sequence = safeSequence)
        }
        val timestamp = text(fields, "timestamp") ?: return invalid(fields, runId = safeRunId, sequence = safeSequence)
        val observedAt = text(fields, "observed_at") ?: return invalid(fields, runId = safeRunId, sequence = safeSequence)
        val eventType = text(fields, "event_type") ?: return invalid(fields, runId = safeRunId, sequence = safeSequence)
        val app = text(fields, "app") ?: return invalid(fields, runId = safeRunId, sequence = safeSequence)
        val title = text(fields, "title") ?: return invalid(fields, runId = safeRunId, sequence = safeSequence)
        val runId = text(fields, "run_id") ?: return invalid(fields, runId = safeRunId, sequence = safeSequence)
        val source = text(fields, "source") ?: return invalid(fields, runId = safeRunId, sequence = safeSequence)
        val sequence = integer(fields["sequence"]) ?: return invalid(fields, runId = safeRunId, sequence = safeSequence)
        val elapsedMs = integer(fields["elapsed_ms"]) ?: return invalid(fields, runId = safeRunId, sequence = safeSequence)
        val state = fields["state"]?.let { (it as? JsonValue.Text)?.value ?: return invalid(fields, runId = safeRunId, sequence = safeSequence) }
        val current = fields["current"]?.let { (it as? JsonValue.BooleanValue)?.value ?: return invalid(fields, runId = safeRunId, sequence = safeSequence) }
        val onLoad = fields["on_load"]?.let { (it as? JsonValue.BooleanValue)?.value ?: return invalid(fields, runId = safeRunId, sequence = safeSequence) }

        if (eventType !in EVENT_TYPES) return invalid(fields, "unknown_event", safeRunId, safeSequence)
        val envelopeValid = sequence >= 1 && elapsedMs >= 0 &&
            (sequence == 1L) == (eventType == "collector_started") &&
            canonicalUuid(runId) && canonicalUtcTimestamp(timestamp) == timestamp &&
            canonicalUtcTimestamp(observedAt) == observedAt
        if (!envelopeValid) return invalid(fields, runId = safeRunId, sequence = safeSequence)

        val validPayload = when {
            eventType in WINDOW_EVENT_TYPES || eventType in IDLE_EVENT_TYPES || eventType in LIFECYCLE_EVENT_TYPES ->
                source == EXPECTED_SOURCE.getValue(eventType)
            eventType == "collector_started" || eventType == "collector_stopped" -> source == "collector"
            eventType == "source_snapshot" -> state in VALID_STATES[source].orEmpty()
            eventType == "source_unavailable" -> source in VALID_STATES
            else -> source == "window"
        }
        val windowSample = source == "window" && eventType != "source_unavailable"
        val onLoadValid = onLoad == null || (onLoad && eventType == "source_snapshot" &&
            source == "window" && state in setOf("none", "unknown"))
        val metadataIsWindow = eventType in WINDOW_EVENT_TYPES || state == "present"
        if (!validPayload || (eventType != "source_snapshot" && state != null) ||
            (windowSample && current == null) || (!windowSample && current != null) ||
            (!windowSample && timestamp != observedAt) || !onLoadValid ||
            !validMetadata(app, title, metadataIsWindow)
        ) {
            return invalid(fields, runId = safeRunId, sequence = safeSequence)
        }

        return RecordParseResult(
            event = Schema1EventRecord(
                timestamp, eventType, app, title, runId, sequence,
                observedAt, elapsedMs, source, state, current, onLoad,
            ),
        )
    }

    private fun validMetadata(app: String, title: String, isWindow: Boolean): Boolean {
        if (!isWindow) return app.isEmpty() && title.isEmpty()
        return !isPythonBlank(app) && app.codePointCount(0, app.length) <= 256 &&
            title.codePointCount(0, title.length) <= 4096 &&
            wellFormedUtf16(app) && wellFormedUtf16(title) &&
            '\u0000' !in app && '\u0000' !in title
    }

    private fun isPythonBlank(value: String): Boolean {
        if (value.isEmpty()) return true
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val whitespace = Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint) ||
                codePoint == 0x0085 || codePoint in 0x001c..0x001f
            if (!whitespace) return false
            index += Character.charCount(codePoint)
        }
        return true
    }

    private fun wellFormedUtf16(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val char = value[index]
            when {
                char.isHighSurrogate() -> {
                    if (index + 1 >= value.length || !value[index + 1].isLowSurrogate()) return false
                    index++
                }
                char.isLowSurrogate() -> return false
            }
            index++
        }
        return true
    }

    private fun validUtcTimestamp(value: String): Boolean = canonicalUtcTimestamp(value) != null

    private fun canonicalUtcTimestamp(value: String): String? {
        if (!UTC_TIMESTAMP.matches(value) || value.substring(0, 4).toIntOrNull() == 0) return null
        return try {
            val parsed = OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            if (parsed.offset != ZoneOffset.UTC) return null
            UTC_MILLIS_FORMAT.format(parsed.toInstant().truncatedTo(ChronoUnit.MILLIS))
        } catch (_: Exception) {
            null
        }
    }

    private fun canonicalUuid(value: String): Boolean = try {
        UUID.fromString(value).toString() == value
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun hasExactKeys(
        fields: Map<String, JsonValue>,
        required: Set<String>,
        optional: Set<String> = emptySet(),
    ): Boolean = fields.keys.containsAll(required) && fields.keys.all { it in required || it in optional }

    private fun text(fields: Map<String, JsonValue>, name: String): String? =
        (fields[name] as? JsonValue.Text)?.value

    private fun integer(value: JsonValue?): Long? {
        val token = (value as? JsonValue.NumberToken)?.value ?: return null
        if (!INTEGER_TOKEN.matches(token)) return null
        return token.toLongOrNull()
    }

    private fun positiveLong(value: JsonValue?): Long? = integer(value)?.takeIf { it > 0 }

    private fun safeRunId(value: JsonValue?): String? =
        (value as? JsonValue.Text)?.value?.takeIf(::canonicalUuid)

    private fun invalid(
        fields: Map<String, JsonValue>,
        code: String = "invalid_fields",
        runId: String? = safeRunId(fields["run_id"]),
        sequence: Long? = positiveLong(fields["sequence"]),
    ) = RecordParseResult(issue = RecordIssue(code, runId, sequence))

    private val EVENT_TYPES = setOf(
        "initial_window", "window_activated", "title_changed", "idle_started", "idle_ended",
        "screen_locked", "screen_unlocked", "system_suspended", "system_resumed",
        "collector_started", "collector_stopped", "source_snapshot", "source_unavailable", "window_cleared",
    )
    private val BUSINESS_EVENT_TYPES = EVENT_TYPES - setOf(
        "collector_started", "collector_stopped", "source_snapshot", "source_unavailable", "window_cleared",
    )
    private val WINDOW_EVENT_TYPES = setOf("initial_window", "window_activated", "title_changed")
    private val IDLE_EVENT_TYPES = setOf("idle_started", "idle_ended")
    private val LIFECYCLE_EVENT_TYPES = setOf("screen_locked", "screen_unlocked", "system_suspended", "system_resumed")
    private val EXPECTED_SOURCE = buildMap {
        WINDOW_EVENT_TYPES.forEach { put(it, "window") }
        IDLE_EVENT_TYPES.forEach { put(it, "idle") }
        put("screen_locked", "screen")
        put("screen_unlocked", "screen")
        put("system_suspended", "sleep")
        put("system_resumed", "sleep")
    }
    private val VALID_STATES = mapOf(
        "window" to setOf("present", "none", "unknown"),
        "idle" to setOf("active", "idle"),
        "screen" to setOf("locked", "unlocked"),
        "sleep" to setOf("preparing", "awake"),
    )
    private val LEGACY_KEYS = setOf("timestamp", "event_type", "app", "title")
    private val RECORD_REQUIRED_KEYS = setOf(
        "schema_version", "timestamp", "event_type", "app", "title", "run_id", "sequence",
        "observed_at", "elapsed_ms", "source",
    )
    private val RECORD_OPTIONAL_KEYS = setOf("state", "current", "on_load")
    private val INTEGER_TOKEN = Regex("-?(0|[1-9][0-9]*)")
    private val UTC_TIMESTAMP = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]{1,6})?(?:Z|\\+00:00)")
    private val UTC_MILLIS_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
}
