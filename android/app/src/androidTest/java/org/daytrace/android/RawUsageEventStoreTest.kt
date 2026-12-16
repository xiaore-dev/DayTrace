package org.daytrace.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import org.json.JSONObject
import android.util.AtomicFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RawUsageEventStoreTest {
    private lateinit var testDirectory: File
    private lateinit var journal: File
    private lateinit var store: RawUsageEventStore

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        testDirectory = File(context.cacheDir, "journal-test-${UUID.randomUUID()}")
        assertTrue(testDirectory.mkdir())
        journal = File(testDirectory, "android-usage-events.jsonl")
        store = RawUsageEventStore(testDirectory)
    }

    @After
    fun tearDown() {
        testDirectory.deleteRecursively()
    }

    @Test
    fun repeatedSyncIsIdempotentAndStillWritesCheckpoint() {
        val candidates = listOf(candidate())

        val first = store.recordSync(true, 0, 100, 110, 210, "read_success", candidates)
        val second = store.recordSync(true, 0, 100, 120, 220, "read_success", candidates)

        assertEquals(1, first.newlyStoredEvents)
        assertEquals(0, second.newlyStoredEvents)
        assertEquals(1, second.totalStoredEvents)
        val records = journal.readLines().map(::JSONObject)
        assertEquals(2, records.count { it.getString("record_type") == "sync_checkpoint" })
        assertEquals(1, records.count { it.getString("record_type") == "usage_event" })
    }

    @Test
    fun identicalEventsInOneQueryKeepTheirMultiplicityAndDeduplicateOnReplay() {
        val candidates = listOf(candidate(), candidate())

        val first = store.recordSync(true, 0, 100, 110, 210, "read_success", candidates)
        val second = store.recordSync(true, 0, 100, 120, 220, "read_success", candidates)

        assertEquals(2, first.newlyStoredEvents)
        assertEquals(2, second.totalStoredEvents)
        assertEquals(0, second.newlyStoredEvents)
        assertEquals(2, store.eventCount())
    }

    @Test
    fun incompleteTailFailsClosedAndIsNotOverwritten() {
        journal.writeText("{\"record_format\":\"daytrace.android.usage-event\"")
        val before = journal.readBytes()

        assertThrows(IOException::class.java) { store.eventCount() }
        assertThrows(IOException::class.java) {
            store.recordSync(true, 0, 100, 110, 210, "read_success", listOf(candidate()))
        }
        assertTrue(before.contentEquals(journal.readBytes()))
    }

    @Test
    fun invalidJsonAndUnknownVersionFailClosed() {
        journal.writeText("not-json\n")
        assertThrows(IOException::class.java) { store.eventCount() }

        journal.writeText(
            JSONObject()
                .put("record_format", "daytrace.android.usage-event")
                .put("record_version", 99)
                .put("record_type", "sync_checkpoint")
                .toString() + "\n",
        )
        assertThrows(IOException::class.java) { store.eventCount() }
    }

    @Test
    fun invalidEventFieldsFailClosed() {
        store.recordSync(true, 0, 100, 110, 210, "read_success", listOf(candidate()))
        val records = journal.readLines().map(::JSONObject)
        records.last().put("event_time_epoch_ms", -1)
        writeRecords(records)

        assertThrows(IOException::class.java) { store.eventCount() }
    }

    @Test
    fun checkpointEventCountMismatchFailsClosed() {
        store.recordSync(true, 0, 100, 110, 210, "read_success", listOf(candidate()))
        val checkpoint = JSONObject(journal.readLines().first())
        writeRecords(listOf(checkpoint))

        assertThrows(IOException::class.java) { store.eventCount() }
    }

    @Test
    fun failedAtomicCommitPreservesPreviousJournal() {
        store.recordSync(true, 0, 100, 110, 210, "read_success", listOf(candidate()))
        val before = journal.readBytes()
        val failingStore = RawUsageEventStore(testDirectory, FinishFailingAtomicFile(journal))

        assertThrows(IOException::class.java) {
            failingStore.recordSync(true, 0, 100, 120, 220, "read_success", listOf(candidate(60)))
        }

        assertTrue(before.contentEquals(journal.readBytes()))
        assertEquals(1, store.eventCount())
    }

    @Test
    fun permissionDeniedCheckpointDoesNotCreateUsageEvents() {
        val outcome = store.recordSync(false, 0, 100, 110, 210, "permission_denied", emptyList())

        assertEquals(0, outcome.totalStoredEvents)
        assertEquals(0, store.eventCount())
        val checkpoint = JSONObject(journal.readLines().single())
        assertEquals("permission_denied", checkpoint.getString("query_status"))
        assertFalse(checkpoint.getBoolean("permission_granted"))
    }

    @Test
    fun snapshotRestoresTheLastStoredRows() {
        store.recordSync(
            true,
            0,
            100,
            110,
            210,
            "read_success",
            listOf(candidate(40), candidate(60).copy(eventType = "ACTIVITY_PAUSED")),
        )

        val snapshot = store.snapshot(maxRows = 1)

        assertEquals(2, snapshot.totalEventCount)
        assertEquals(1, snapshot.recentRows.size)
        assertEquals(60, snapshot.recentRows.single().eventTimeMs)
        assertEquals("ACTIVITY_PAUSED", snapshot.recentRows.single().eventType)
        assertEquals(
            StoredSyncSummary(0, 100, 110, "read_success", true, 2, 2),
            snapshot.lastSync,
        )
    }

    @Test
    fun snapshotRestoresCheckpointEvenWhenQueryReturnsNoEvents() {
        store.recordSync(false, 0, 100, 110, 210, "permission_denied", emptyList())

        val snapshot = store.snapshot(maxRows = 10)

        assertEquals(0, snapshot.totalEventCount)
        assertEquals(
            StoredSyncSummary(0, 100, 110, "permission_denied", false, 0, 0),
            snapshot.lastSync,
        )
    }

    @Test
    fun snapshotRestoresRecentCheckpointsNewestFirstWithoutDroppingStoredHistory() {
        store.recordSync(true, 0, 100, 110, 210, "read_success", listOf(candidate(50)))
        store.recordSync(false, 100, 200, 220, 320, "permission_denied", emptyList())

        val snapshot = store.snapshot(maxRows = 10)

        assertEquals(2, snapshot.recentSyncs.size)
        assertEquals("permission_denied", snapshot.recentSyncs.first().queryStatus)
        assertEquals("read_success", snapshot.recentSyncs.last().queryStatus)
        assertEquals(snapshot.recentSyncs.first(), snapshot.lastSync)
        assertEquals(2, journal.readLines().map(::JSONObject).count { it.getString("record_type") == "sync_checkpoint" })
    }

    @Test
    fun clearRemovesJournalAndCountReturnsZero() {
        store.recordSync(true, 0, 100, 110, 210, "read_success", listOf(candidate()))
        assertTrue(journal.exists())

        store.clear()

        assertFalse(journal.exists())
        assertEquals(0, store.eventCount())
    }

    private fun candidate(eventTimeMs: Long = 50) = UsageCandidate(
        eventTimeMs = eventTimeMs,
        eventType = "ACTIVITY_RESUMED",
        packageName = "org.example.synthetic",
        classNameForIdentity = "org.example.synthetic.MainActivity",
    )

    private fun writeRecords(records: List<JSONObject>) {
        journal.writeText(records.joinToString(separator = "\n", postfix = "\n") { it.toString() })
    }

    private class FinishFailingAtomicFile(baseFile: File) : AtomicFile(baseFile) {
        override fun finishWrite(stream: FileOutputStream) {
            throw IOException("synthetic atomic commit failure")
        }
    }
}
