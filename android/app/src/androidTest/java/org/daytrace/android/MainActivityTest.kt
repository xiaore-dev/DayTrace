package org.daytrace.android

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val device by lazy { UiDevice.getInstance(instrumentation) }

    @After
    fun cleanLocalData() {
        RawUsageEventStore(context.filesDir).clear()
        device.executeShellCommand("cmd appops set ${context.packageName} GET_USAGE_STATS default")
    }

    @Test
    fun launchShowsPermissionAndLocalOnlyControls() {
        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(device.wait(Until.hasObject(By.text("DayTrace Android")), TIMEOUT_MS))
            assertNotNull(device.findObject(By.textContains("Usage Access:")))
            assertNotNull(device.findObject(By.text("Open Usage Access settings")))
            assertNotNull(device.findObject(By.text("Save last 24 hours locally")))
            assertNotNull(device.findObject(By.text("This journal is not schema 1 and does not classify activity.")))
            assertNotNull(device.findObject(By.text("Clear local data")))
        }
    }

    @Test
    fun clearRequiresConfirmationAndThenRemovesStoredJournal() {
        RawUsageEventStore(context.filesDir).recordSync(
            permissionGranted = true,
            queryStartMs = 0,
            queryEndMs = 100,
            observedAtMs = 110,
            observedElapsedMs = 210,
            queryStatus = "read_success",
            candidates = listOf(
                UsageCandidate(50, "ACTIVITY_RESUMED", "org.example.synthetic", "ExampleActivity"),
            ),
        )
        val journal = File(context.filesDir, "android-usage-events.jsonl")
        assertTrue(journal.exists())

        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(device.wait(Until.hasObject(By.textContains("1 stored locally")), TIMEOUT_MS))
            assertNotNull(device.findObject(By.text("org.example.synthetic")))
            device.findObject(By.text("Clear local data")).click()

            assertTrue(device.wait(Until.hasObject(By.text("Clear local event data?")), TIMEOUT_MS))
            assertNotNull(device.findObject(By.text("This removes the app-private raw event journal from this device.")))
            assertTrue(journal.exists())
            device.findObject(By.text("Clear")).click()

            assertTrue(device.wait(Until.hasObject(By.text("Local event data was cleared.")), TIMEOUT_MS))
            assertTrue(device.wait(Until.hasObject(By.textContains("0 stored locally")), TIMEOUT_MS))
            assertFalse(journal.exists())
        }
    }

    @Test
    fun eventListShowsTypedPlatformSignalsAndTheirLimits() {
        RawUsageEventStore(context.filesDir).recordSync(
            permissionGranted = true,
            queryStartMs = 0,
            queryEndMs = 200,
            observedAtMs = 210,
            observedElapsedMs = 310,
            queryStatus = "read_success",
            candidates = listOf(
                UsageCandidate(50, "ACTIVITY_RESUMED", "org.example.synthetic", "SyntheticActivity"),
                UsageCandidate(100, "KEYGUARD_SHOWN", "android", "Keyguard"),
                UsageCandidate(150, "USER_INTERACTION", "org.example.synthetic", "SyntheticActivity"),
            ),
        )

        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(device.wait(Until.hasObject(By.text("Typed observations below are platform signals, not DayTrace activity states.")), TIMEOUT_MS))
            assertTrue(device.wait(Until.hasObject(By.textContains("3 stored locally")), TIMEOUT_MS))
            assertTrue(device.wait(Until.hasObject(By.text("Activity resumed signals")), TIMEOUT_MS))
            assertNotNull(device.findObject(By.textContains("Counts in the events shown below")))
            assertNotNull(device.findObject(By.text("org.example.synthetic")))
            assertFalse(device.hasObject(By.text("ACTIVE")))
        }
    }

    @Test
    fun previousSyncCheckpointsCanBeExpandedFromLocalJournal() {
        val store = RawUsageEventStore(context.filesDir)
        store.recordSync(
            true,
            0,
            100,
            110,
            210,
            "read_success",
            listOf(UsageCandidate(50, "ACTIVITY_RESUMED", "org.example.synthetic", "SyntheticActivity")),
        )
        store.recordSync(false, 100, 200, 220, 320, "permission_denied", emptyList())

        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(device.wait(Until.hasObject(By.textContains("permission_denied")), TIMEOUT_MS))
            device.findObject(By.text("Show previous syncs")).click()
            assertTrue(device.wait(Until.hasObject(By.textContains("read_success")), TIMEOUT_MS))
            assertTrue(device.hasObject(By.textContains("1 matching / 1 new")))
        }
    }

    @Test
    fun revokedUsageAccessIsRefreshedAndSyncRecordsDenial() {
        device.executeShellCommand("cmd appops set ${context.packageName} GET_USAGE_STATS allow")

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertTrue(device.wait(Until.hasObject(By.text("Usage Access: granted")), TIMEOUT_MS))
            device.executeShellCommand("cmd appops set ${context.packageName} GET_USAGE_STATS ignore")
            scenario.recreate()

            assertTrue(device.wait(Until.hasObject(By.text("Usage Access: not granted")), TIMEOUT_MS))
            device.findObject(By.text("Save last 24 hours locally")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Usage Access was not granted. No usage events were read.")), TIMEOUT_MS))
            assertTrue(device.wait(Until.hasObject(By.textContains("permission_denied")), TIMEOUT_MS))
            assertNotNull(device.findObject(By.textContains("0 matching · 0 newly saved")))

            val journal = File(context.filesDir, "android-usage-events.jsonl")
            val checkpoint = JSONObject(journal.readLines().single())
            assertTrue(checkpoint.has("sync_id"))
            assertTrue(checkpoint.getString("query_status") == "permission_denied")
            assertTrue(RawUsageEventStore(context.filesDir).eventCount() == 0)
        }
    }

    @Test
    fun deniedSyncKeepsPreviouslyStoredEventsVisible() {
        device.executeShellCommand("cmd appops set ${context.packageName} GET_USAGE_STATS ignore")
        RawUsageEventStore(context.filesDir).recordSync(
            permissionGranted = true,
            queryStartMs = 0,
            queryEndMs = 100,
            observedAtMs = 110,
            observedElapsedMs = 210,
            queryStatus = "read_success",
            candidates = listOf(
                UsageCandidate(50, "ACTIVITY_RESUMED", "org.example.synthetic", "SyntheticActivity"),
            ),
        )

        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(device.wait(Until.hasObject(By.textContains("1 stored locally")), TIMEOUT_MS))
            device.findObject(By.text("Save last 24 hours locally")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Usage Access was not granted. No usage events were read.")), TIMEOUT_MS))
            assertTrue(device.wait(Until.hasObject(By.textContains("1 events shown · 1 stored locally")), TIMEOUT_MS))

            val records = File(context.filesDir, "android-usage-events.jsonl").readLines().map(::JSONObject)
            assertTrue(records.any { it.optString("record_type") == "usage_event" })
            assertEquals("permission_denied", records.last().getString("query_status"))
        }
    }

    @Test
    fun corruptJournalShowsSyncFailureAndRemainsUntouched() {
        val journal = File(context.filesDir, "android-usage-events.jsonl")
        journal.writeText("not-json\n")
        val original = journal.readBytes()

        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(device.wait(Until.hasObject(By.textContains("could not be read")), TIMEOUT_MS))
            device.findObject(By.text("Save last 24 hours locally")).click()
            assertTrue(device.wait(Until.hasObject(By.textContains("Sync failed")), TIMEOUT_MS))
            assertTrue(original.contentEquals(journal.readBytes()))
        }
    }

    private companion object {
        val TIMEOUT_MS = TimeUnit.SECONDS.toMillis(5)
    }
}
