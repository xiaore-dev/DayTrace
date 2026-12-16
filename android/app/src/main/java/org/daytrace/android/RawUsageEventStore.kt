package org.daytrace.android

import android.util.AtomicFile
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

internal data class UsageCandidate(
    val eventTimeMs: Long,
    val eventType: String,
    val packageName: String,
    val classNameForIdentity: String,
)

internal data class StoredUsageRow(
    val eventTimeMs: Long,
    val eventType: String,
    val packageName: String,
)

internal data class SyncOutcome(
    val syncId: String,
    val returnedEvents: Int,
    val newlyStoredEvents: Int,
    val totalStoredEvents: Int,
    val rows: List<StoredUsageRow>,
    val queryStatus: String,
)

internal data class StoredUsageSnapshot(
    val totalEventCount: Int,
    val recentRows: List<StoredUsageRow>,
    val lastSync: StoredSyncSummary?,
    val recentSyncs: List<StoredSyncSummary>,
)

internal data class StoredSyncSummary(
    val queryStartMs: Long,
    val queryEndMs: Long,
    val observedAtMs: Long,
    val queryStatus: String,
    val permissionGranted: Boolean,
    val returnedEvents: Int,
    val newlyStoredEvents: Int,
)

/** App-private raw event journal. This is not the cross-platform schema 1 contract. */
internal class RawUsageEventStore(
    filesDir: File,
    private val atomicFile: AtomicFile = AtomicFile(File(filesDir, FILE_NAME)),
) {

    @Synchronized
    @Throws(IOException::class)
    fun recordSync(
        permissionGranted: Boolean,
        queryStartMs: Long,
        queryEndMs: Long,
        observedAtMs: Long,
        observedElapsedMs: Long,
        queryStatus: String,
        candidates: List<UsageCandidate>,
    ): SyncOutcome {
        require(queryStatus in QUERY_STATUSES)
        require(queryStartMs >= 0 && queryEndMs >= queryStartMs)
        require(observedAtMs >= 0 && observedElapsedMs >= 0)
        require(
            if (queryStatus == "read_success") candidates.isNotEmpty()
            else candidates.isEmpty(),
        )
        require(queryStatus != "permission_denied" || !permissionGranted)
        candidates.forEach { candidate ->
            require(candidate.eventTimeMs >= 0)
            require(candidate.eventType in EVENT_TYPES)
            require(candidate.packageName.isNotBlank())
        }
        val syncId = UUID.randomUUID().toString()
        val existing = readRecords()
        val knownIds = existing.asSequence()
            .filter { it.optString("record_type") == "usage_event" }
            .map { it.getString("event_id") }
            .toHashSet()

        val checkpoint = JSONObject()
            .put("record_format", RECORD_FORMAT)
            .put("record_version", RECORD_VERSION)
            .put("record_type", "sync_checkpoint")
            .put("sync_id", syncId)
            .put("permission_granted", permissionGranted)
            .put("query_start_epoch_ms", queryStartMs)
            .put("query_end_epoch_ms", queryEndMs)
            .put("observed_at_epoch_ms", observedAtMs)
            .put("observed_elapsed_ms", observedElapsedMs)
            .put("query_status", queryStatus)
            .put("returned_event_count", candidates.size)

        val eventRecords = mutableListOf<JSONObject>()
        val seenOccurrences = mutableMapOf<String, Int>()
        val rows = candidates.map { candidate ->
            val signature = eventSignature(candidate)
            val occurrence = seenOccurrences.getOrDefault(signature, 0)
            seenOccurrences[signature] = occurrence + 1
            val eventId = eventId(signature, occurrence)
            if (knownIds.add(eventId)) {
                eventRecords += JSONObject()
                    .put("record_format", RECORD_FORMAT)
                    .put("record_version", RECORD_VERSION)
                    .put("record_type", "usage_event")
                    .put("event_id", eventId)
                    .put("sync_id", syncId)
                    .put("event_time_epoch_ms", candidate.eventTimeMs)
                    .put("observed_at_epoch_ms", observedAtMs)
                    .put("observed_elapsed_ms", observedElapsedMs)
                    .put("event_type", candidate.eventType)
                    .put("package_name", candidate.packageName)
            }
            StoredUsageRow(candidate.eventTimeMs, candidate.eventType, candidate.packageName)
        }
        checkpoint.put("newly_stored_event_count", eventRecords.size)

        val nextRecords = existing + checkpoint + eventRecords
        writeRecordsAtomically(nextRecords)
        val total = knownIds.size
        return SyncOutcome(syncId, candidates.size, eventRecords.size, total, rows, queryStatus)
    }

    @Synchronized
    @Throws(IOException::class)
    fun snapshot(maxRows: Int): StoredUsageSnapshot {
        require(maxRows >= 0)
        val records = readRecords()
        val events = records.filter { it.getString("record_type") == "usage_event" }
        val recentRows = events.takeLast(maxRows).map { record ->
            StoredUsageRow(
                eventTimeMs = record.getLong("event_time_epoch_ms"),
                eventType = record.getString("event_type"),
                packageName = record.getString("package_name"),
            )
        }
        val recentSyncs = records
            .filter { it.getString("record_type") == "sync_checkpoint" }
            .takeLast(MAX_VISIBLE_SYNCS)
            .map { checkpoint ->
                StoredSyncSummary(
                    queryStartMs = checkpoint.getLong("query_start_epoch_ms"),
                    queryEndMs = checkpoint.getLong("query_end_epoch_ms"),
                    observedAtMs = checkpoint.getLong("observed_at_epoch_ms"),
                    queryStatus = checkpoint.getString("query_status"),
                    permissionGranted = checkpoint.getBoolean("permission_granted"),
                    returnedEvents = checkpoint.getInt("returned_event_count"),
                    newlyStoredEvents = checkpoint.getInt("newly_stored_event_count"),
                )
            }
            .toList()
            .asReversed()
        return StoredUsageSnapshot(events.size, recentRows, recentSyncs.firstOrNull(), recentSyncs)
    }

    @Synchronized
    @Throws(IOException::class)
    fun eventCount(): Int = snapshot(0).totalEventCount

    @Synchronized
    fun clear() {
        atomicFile.delete()
    }

    private fun readRecords(): List<JSONObject> {
        val bytes = try {
            atomicFile.openRead().use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            return emptyList()
        }
        if (bytes.isEmpty()) return emptyList()
        if (bytes.last() != '\n'.code.toByte()) {
            throw IOException("incomplete local event journal")
        }
        val records = bytes.toString(StandardCharsets.UTF_8)
            .lineSequence()
            .filter { it.isNotEmpty() }
            .map { line ->
                val record = try {
                    JSONObject(line)
                } catch (_: Exception) {
                    throw IOException("invalid local event journal")
                }
                validateRecord(record)
            }
            .toList()
        validateJournal(records)
        return records
    }

    private fun validateRecord(record: JSONObject): JSONObject {
        if (record.optString("record_format") != RECORD_FORMAT ||
            record.optInt("record_version") != RECORD_VERSION
        ) {
            throw IOException("unsupported local event journal")
        }
        when (record.optString("record_type")) {
            "sync_checkpoint" -> {
                val syncId = stringField(record, "sync_id")
                requireUuid(syncId)
                if (record.opt("permission_granted") !is Boolean) {
                    throw IOException("invalid local event journal")
                }
                val start = nonNegativeLongField(record, "query_start_epoch_ms")
                val end = nonNegativeLongField(record, "query_end_epoch_ms")
                nonNegativeLongField(record, "observed_at_epoch_ms")
                nonNegativeLongField(record, "observed_elapsed_ms")
                val status = stringField(record, "query_status")
                if (status !in QUERY_STATUSES || end < start) {
                    throw IOException("invalid local event journal")
                }
                val returned = nonNegativeIntField(record, "returned_event_count")
                val newlyStored = nonNegativeIntField(record, "newly_stored_event_count")
                if (newlyStored > returned ||
                    (status == "read_success") != (returned > 0) ||
                    (status == "permission_denied" && record.getBoolean("permission_granted"))
                ) {
                    throw IOException("invalid local event journal")
                }
            }
            "usage_event" -> {
                val eventId = stringField(record, "event_id")
                if (!EVENT_ID_REGEX.matches(eventId)) throw IOException("invalid local event journal")
                requireUuid(stringField(record, "sync_id"))
                nonNegativeLongField(record, "event_time_epoch_ms")
                nonNegativeLongField(record, "observed_at_epoch_ms")
                nonNegativeLongField(record, "observed_elapsed_ms")
                if (stringField(record, "event_type") !in EVENT_TYPES ||
                    stringField(record, "package_name").isBlank()
                ) {
                    throw IOException("invalid local event journal")
                }
            }
            else -> throw IOException("invalid local event journal")
        }
        return record
    }

    private fun validateJournal(records: List<JSONObject>) {
        val checkpoints = records.filter { it.getString("record_type") == "sync_checkpoint" }
        val syncIds = checkpoints.map { it.getString("sync_id") }
        if (syncIds.size != syncIds.toSet().size) throw IOException("invalid local event journal")
        val events = records.filter { it.getString("record_type") == "usage_event" }
        val eventIds = events.map { it.getString("event_id") }
        if (eventIds.size != eventIds.toSet().size) throw IOException("invalid local event journal")

        val eventsBySync = events.groupingBy { it.getString("sync_id") }.eachCount()
        checkpoints.forEach { checkpoint ->
            if (eventsBySync.getOrDefault(checkpoint.getString("sync_id"), 0) !=
                checkpoint.getInt("newly_stored_event_count")
            ) {
                throw IOException("invalid local event journal")
            }
        }
        if (eventsBySync.keys.any { it !in syncIds }) throw IOException("invalid local event journal")
    }

    private fun stringField(record: JSONObject, name: String): String =
        record.opt(name) as? String ?: throw IOException("invalid local event journal")

    private fun nonNegativeLongField(record: JSONObject, name: String): Long {
        val number = record.opt(name) as? Number ?: throw IOException("invalid local event journal")
        val value = number.toLong()
        if (value < 0 || number.toDouble() != value.toDouble()) {
            throw IOException("invalid local event journal")
        }
        return value
    }

    private fun nonNegativeIntField(record: JSONObject, name: String): Int {
        val value = nonNegativeLongField(record, name)
        if (value > Int.MAX_VALUE) throw IOException("invalid local event journal")
        return value.toInt()
    }

    private fun requireUuid(value: String) {
        val uuid = try {
            UUID.fromString(value)
        } catch (_: IllegalArgumentException) {
            throw IOException("invalid local event journal")
        }
        if (uuid.toString() != value) throw IOException("invalid local event journal")
    }

    private fun writeRecordsAtomically(records: List<JSONObject>) {
        val bytes = ByteArrayOutputStream()
        records.forEach { record ->
            bytes.write(record.toString().toByteArray(StandardCharsets.UTF_8))
            bytes.write('\n'.code)
        }
        val output = atomicFile.startWrite()
        try {
            output.write(bytes.toByteArray())
            atomicFile.finishWrite(output)
        } catch (error: Exception) {
            atomicFile.failWrite(output)
            if (error is IOException) throw error
            throw IOException("could not write local event journal")
        }
    }

    private fun eventSignature(candidate: UsageCandidate): String = listOf(
            candidate.eventTimeMs.toString(),
            candidate.eventType,
            candidate.packageName,
            candidate.classNameForIdentity,
        ).joinToString("\u0000")

    private fun eventId(signature: String, occurrence: Int): String {
        val canonical = "$signature\u0000$occurrence"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    private companion object {
        const val FILE_NAME = "android-usage-events.jsonl"
        const val RECORD_FORMAT = "daytrace.android.usage-event"
        const val RECORD_VERSION = 1
        const val MAX_VISIBLE_SYNCS = 10
        val QUERY_STATUSES = setOf("read_success", "empty_result", "null_stream", "permission_denied", "read_failed")
        val EVENT_TYPES = setOf(
            "ACTIVITY_RESUMED", "ACTIVITY_PAUSED", "ACTIVITY_STOPPED",
            "KEYGUARD_SHOWN", "KEYGUARD_HIDDEN", "SCREEN_INTERACTIVE",
            "SCREEN_NON_INTERACTIVE", "DEVICE_SHUTDOWN", "DEVICE_STARTUP",
            "USER_INTERACTION",
        )
        val EVENT_ID_REGEX = Regex("[0-9a-f]{64}")
    }
}
