package org.daytrace.core

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReplayEngineTest {
    private val assets get() = InstrumentationRegistry.getInstrumentation().context.assets

    @Test
    fun activeIdleFixtureReplaysToTheExpectedClassificationAndOwnership() {
        val run = replayFixture("active-idle.jsonl").runs.single()
        assertTrue(run.normalStop)
        assertEquals(1000L, run.cutoff?.elapsedMs)
        val end = run.points.last()
        assertEquals(400L, end.elapsedMs)
        assertEquals(ActivityClass.IDLE, end.activity)
        assertEquals(null, end.app)
        assertEquals(emptySet<String>(), end.qualityFlags)
    }

    @Test
    fun sequenceGapProducesUnknownDataGapUntilSourcesAndWindowRecover() {
        val replay = replayFixture("sequence-gap.jsonl")
        val run = replay.runs.single()
        assertEquals(listOf("sequence_gap"), replay.diagnostics.map { it.code })
        assertEquals(listOf(ReplayGap(0L, 600L, listOf("sequence_gap"))), run.gaps)
        assertTrue(run.points.any { it.elapsedMs == 0L && it.qualityFlags.contains("data_gap") })
        assertTrue(run.points.any { it.elapsedMs == 603L && it.activity == ActivityClass.ACTIVE && it.app == "Editor" })
    }

    @Test
    fun windowTtlExpiresAtNinetySeconds() {
        val run = replayFixture("window-ttl.jsonl").runs.single()
        assertTrue(run.points.any { it.elapsedMs == 90_000L && it.activity == ActivityClass.UNKNOWN })
        assertFalse(run.points.any { it.elapsedMs > 90_000L && it.elapsedMs < 90_001L })
    }

    @Test
    fun duplicateLifecycleAndUnavailableSourcesDoNotInventWindowLoss() {
        val lines = fixtureLines("active-idle.jsonl")
        val transition = JSONObject(String(lines[5], Charsets.UTF_8))
            .put("event_type", "system_resumed")
            .put("source", "sleep")
        val parsed = lines.mapIndexed { index, bytes ->
            val row = if (index == 5) (transition.toString() + "\n").toByteArray() else bytes
            ReplayInput(index + 1, DayTraceRecordParser.parseLine(row))
        }
        val replay = ReplayEngine.replay(parsed)
        val point = replay.runs.single().points.last()
        assertEquals(ActivityClass.ACTIVE, point.activity)
        assertEquals("Editor", point.app)

        val unavailable = JSONObject(String(lines[5], Charsets.UTF_8))
            .put("event_type", "source_unavailable")
            .put("source", "idle")
        val unavailableReplay = ReplayEngine.replay(lines.mapIndexed { index, bytes ->
            val row = if (index == 5) (unavailable.toString() + "\n").toByteArray() else bytes
            ReplayInput(index + 1, DayTraceRecordParser.parseLine(row))
        })
        val unknown = unavailableReplay.runs.single().points.last { it.elapsedMs == 400L }
        assertEquals(ActivityClass.UNKNOWN, unknown.activity)
        assertEquals(WindowDimension.PRESENT, unknown.state.window)
    }

    @Test
    fun duplicateAndConflictingSequencesAreDistinguishedAndConflictRetractsEvidence() {
        val lines = fixtureLines("active-idle.jsonl")
        val conflict = JSONObject(String(lines[4], Charsets.UTF_8)).put("app", "Conflicting synthetic app")
        val replay = replayLines(lines.take(5) + lines[4] + (conflict.toString() + "\n").toByteArray() + lines.drop(5))
        assertEquals(1, replay.diagnostics.count { it.code == "duplicate" })
        assertEquals(2, replay.diagnostics.count { it.code == "sequence_conflict" })
        assertEquals(400L, replay.runs.single().gaps.single().beforeMs)
        assertFalse(replay.runs.single().points.any { it.elapsedMs == 0L && it.activity == ActivityClass.ACTIVE })
    }

    @Test
    fun sequenceAndElapsedRegressionsDoNotExtendTheTrustedCutoff() {
        val base = fixtureLines("active-idle.jsonl")
        val sequenceRegression = JSONObject(String(base[5], Charsets.UTF_8)).put("sequence", 8)
        val regressedStop = JSONObject(String(base[6], Charsets.UTF_8)).put("sequence", 7)
        val sequenceResult = replayLines(base.take(5) + listOf(
            (sequenceRegression.toString() + "\n").toByteArray(),
            (regressedStop.toString() + "\n").toByteArray(),
        ))
        assertTrue(sequenceResult.diagnostics.any { it.code == "sequence_gap" })
        assertTrue(sequenceResult.diagnostics.any { it.code == "sequence_regression" })
        assertEquals(400L, sequenceResult.runs.single().cutoff?.elapsedMs)
        assertFalse(sequenceResult.runs.single().normalStop)

        val elapsedRegression = JSONObject(String(base[6], Charsets.UTF_8))
            .put("elapsed_ms", 300)
            .put("timestamp", "2026-01-01T00:00:00.300Z")
            .put("observed_at", "2026-01-01T00:00:00.300Z")
        val elapsedResult = replayLines(base.take(6) + (elapsedRegression.toString() + "\n").toByteArray())
        assertTrue(elapsedResult.diagnostics.any { it.code == "elapsed_regression" })
        assertEquals(400L, elapsedResult.runs.single().cutoff?.elapsedMs)
        assertTrue(elapsedResult.runs.single().gaps.any { it.afterMs == 400L && it.beforeMs == null })
    }

    @Test
    fun interleavedRunsGetIndependentDiagnosticsAndClockAnomalyUsesElapsedAxis() {
        val first = fixtureLines("active-idle.jsonl")
        val second = fixtureLines("locked-after-resume.jsonl")
        val interleaved = replayLines(listOf(first[0], second[0]) + first.drop(1) + second.drop(1))
        assertEquals(2, interleaved.diagnostics.count { it.code == "interleaved_run" })
        assertEquals(2, interleaved.runs.size)

        val clockShift = JSONObject(String(first[5], Charsets.UTF_8))
            .put("timestamp", "2026-01-01T00:00:02.400Z")
            .put("observed_at", "2026-01-01T00:00:02.400Z")
        val shifted = replayLines(first.take(5) + (clockShift.toString() + "\n").toByteArray() + first.drop(6))
        assertTrue(shifted.diagnostics.any { it.code == "wall_clock_anomaly" })
        assertEquals(1000L, shifted.runs.single().cutoff?.elapsedMs)
        assertTrue(SessionBuilder.build(shifted).sessions.any { "wall_clock_anomaly" in it.qualityFlags })
    }

    @Test
    fun impossibleWindowAgeAndNoncurrentWindowAreRejectedWithoutFakeActivity() {
        val base = fixtureLines("active-idle.jsonl")
        val aged = JSONObject(String(base[4], Charsets.UTF_8))
            .put("timestamp", "2026-01-01T00:00:00.000Z")
            .put("observed_at", "2026-01-01T00:02:00.000Z")
        val invalidAge = replayLines(base.take(4) + (aged.toString() + "\n").toByteArray() + base.drop(5))
        assertTrue(invalidAge.diagnostics.any { it.code == "invalid_window_age" })
        assertEquals(ActivityClass.UNKNOWN, invalidAge.runs.single().points.last { it.elapsedMs == 0L }.activity)

        val notCurrent = JSONObject(String(base[4], Charsets.UTF_8)).put("current", false)
        val ignored = replayLines(base.take(4) + (notCurrent.toString() + "\n").toByteArray() + base.drop(5))
        assertTrue(ignored.diagnostics.any { it.code == "noncurrent_window" })
        assertFalse(ignored.runs.single().points.any { it.activity == ActivityClass.ACTIVE })
    }

    @Test
    fun sharedFixturesMatchRunCountsAndDiagnosticCodes() {
        val expected = JSONObject(assets.open("expected.json").bufferedReader().use { it.readText() })
        expected.keys().forEach { fixture ->
            val replay = replayFixture(fixture)
            val oracle = expected.getJSONObject(fixture)
            assertEquals("$fixture run count", oracle.getInt("runs"), replay.runs.size)
            assertEquals("$fixture normal run count", oracle.getInt("normal_runs"), replay.runs.count { it.normalStop })
            val expectedDiagnostics = oracle.getJSONArray("diagnostics").let { array ->
                (0 until array.length()).map { array.getString(it) }.sorted()
            }
            assertEquals("$fixture diagnostics", expectedDiagnostics, replay.diagnostics.map { it.code }.sorted())

            val sessions = SessionBuilder.build(replay)
            val expectedSessions = oracle.getJSONArray("sessions")
            assertEquals("$fixture session count", expectedSessions.length(), sessions.sessions.size)
            sessions.sessions.forEachIndexed { index, actual ->
                val wanted = expectedSessions.getJSONObject(index)
                assertEquals("$fixture session $index start", wanted.getLong("start_elapsed_ms"), actual.startElapsedMs)
                assertEquals("$fixture session $index end", wanted.getLong("end_elapsed_ms"), actual.endElapsedMs)
                assertEquals("$fixture session $index state", wanted.getString("state"), actual.state.name)
                assertEquals("$fixture session $index app", wanted.optString("app").takeUnless { it == "" || it == "null" }, actual.app)
                assertEquals("$fixture session $index title", wanted.optString("title").takeUnless { it == "" || it == "null" }, actual.title)
                val expectedQuality = wanted.getJSONArray("quality_flags").let { array ->
                    (0 until array.length()).map { array.getString(it) }.toSet()
                }
                assertEquals("$fixture session $index quality", expectedQuality, actual.qualityFlags)
            }
            val summary = StatisticsEngine.summarize(sessions)
            val expectedStats = oracle.getJSONObject("statistics_ms")
            assertEquals("$fixture coverage", expectedStats.getLong("coverage"), summary.coverageMs)
            assertEquals("$fixture classified", expectedStats.getLong("classified"), summary.classifiedMs)
            assertEquals("$fixture active", expectedStats.getLong("active"), summary.activeMs)
            assertEquals("$fixture idle", expectedStats.getLong("idle"), summary.idleMs)
            assertEquals("$fixture locked", expectedStats.getLong("locked"), summary.lockedMs)
            assertEquals("$fixture suspended", expectedStats.getLong("suspended"), summary.suspendedMs)
            assertEquals("$fixture unknown", expectedStats.getLong("unknown"), summary.unknownMs)
            assertEquals("$fixture run count", oracle.getInt("runs"), summary.runCount)
            assertEquals("$fixture positive session count", sessions.sessions.size, summary.sessionCount)
            val expectedApplications = oracle.getJSONArray("applications")
            assertEquals("$fixture application count", expectedApplications.length(), summary.applications.size)
            summary.applications.forEachIndexed { index, actual ->
                val wanted = expectedApplications.getJSONObject(index)
                assertEquals("$fixture app $index name", wanted.getString("app"), actual.app)
                assertEquals("$fixture app $index duration", wanted.getLong("duration_ms"), actual.durationMs)
                assertEquals("$fixture app $index sessions", wanted.getInt("session_count"), actual.sessionCount)
                assertEquals("$fixture app $index share", wanted.getDouble("active_share"), actual.activeShare, 0.000000001)
            }
        }
    }

    private fun replayFixture(name: String): ReplayOutput {
        return replayLines(fixtureLines(name))
    }

    private fun replayLines(lines: List<ByteArray>): ReplayOutput = ReplayEngine.replay(lines.mapIndexed { index, line ->
            ReplayInput(index + 1, DayTraceRecordParser.parseLine(line))
        })

    private fun fixtureLines(name: String): List<ByteArray> {
        val bytes = assets.open(name).use { it.readBytes() }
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
