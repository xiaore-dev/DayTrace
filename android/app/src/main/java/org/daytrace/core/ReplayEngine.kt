package org.daytrace.core

import java.time.Duration
import java.time.OffsetDateTime

private const val WINDOW_TTL_MS = 90_000L
private const val WALL_DRIFT_MS = 1_000L

data class ReplayInput(val line: Int, val result: RecordParseResult)
data class ReplayEvidence(
    val line: Int,
    val sequence: Long,
    val elapsedMs: Long,
    val timestamp: String,
    val observedAt: String,
    val eventType: String,
    val source: String,
    val observationBoundary: Boolean = false,
)
data class ReplayDiagnostic(val line: Int, val code: String, val runId: String? = null, val sequence: Long? = null)
data class ReplayGap(val afterMs: Long?, val beforeMs: Long?, val reasons: List<String>)
data class ReplayPoint(
    val runId: String,
    val elapsedMs: Long,
    val state: UnifiedState,
    val activity: ActivityClass,
    val app: String?,
    val title: String?,
    val qualityFlags: Set<String>,
    val reasons: List<String>,
)
data class ReplayedRun(
    val runId: String,
    val started: ReplayEvidence?,
    val cutoff: ReplayEvidence?,
    val normalStop: Boolean,
    val clockAnomaly: Boolean,
    val gaps: List<ReplayGap>,
    val points: List<ReplayPoint>,
    val evidence: List<ReplayEvidence>,
)
data class ReplayOutput(val runs: List<ReplayedRun>, val diagnostics: List<ReplayDiagnostic>)

/** Deterministic schema-1 replay. Inputs retain physical line order; timestamps never sort events. */
object ReplayEngine {
    private data class Entry(val line: Int, val event: Schema1EventRecord? = null, val issue: RecordIssue? = null)
    private data class Journal(
        val entries: MutableList<Entry> = mutableListOf(),
        val firstBySequence: MutableMap<Long, Schema1EventRecord> = mutableMapOf(),
        val conflicts: MutableSet<Long> = mutableSetOf(),
        val duplicates: MutableSet<Int> = mutableSetOf(),
    )

    fun replay(inputs: List<ReplayInput>): ReplayOutput {
        val diagnostics = mutableListOf<ReplayDiagnostic>()
        val journals = linkedMapOf<String, Journal>()
        var currentRun: String? = null
        for (input in inputs) {
            when (val parsed = input.result) {
                is RecordParseResult -> {
                    val event = parsed.event as? Schema1EventRecord
                    if (event == null) {
                        val issue = parsed.issue ?: RecordIssue("legacy_record")
                        diagnostics += ReplayDiagnostic(input.line, issue.code, issue.runId, issue.sequence)
                        listOfNotNull(currentRun, issue.runId).distinct().forEach { id ->
                            journals[id]?.entries?.add(Entry(input.line, issue = issue))
                        }
                        continue
                    }
                    val journal = journals.getOrPut(event.runId) { Journal() }
                    val previous = journal.firstBySequence[event.sequence]
                    if (previous == event) {
                        diagnostics += ReplayDiagnostic(input.line, "duplicate", event.runId, event.sequence)
                        journal.duplicates += input.line
                        journal.entries += Entry(input.line, event)
                        continue
                    }
                    if (previous != null) journal.conflicts += event.sequence
                    else journal.firstBySequence[event.sequence] = event
                    if (currentRun != event.runId && journal.entries.isNotEmpty()) {
                        journal.entries += Entry(input.line, issue = RecordIssue("interleaved_run", event.runId, event.sequence))
                        diagnostics += ReplayDiagnostic(input.line, "interleaved_run", event.runId, event.sequence)
                    }
                    currentRun = event.runId
                    journal.entries += Entry(input.line, event)
                }
            }
        }
        val runs = journals.map { (id, journal) -> replayRun(id, journal, diagnostics) }
        return ReplayOutput(runs, diagnostics.sortedBy { it.line })
    }

    private fun replayRun(id: String, journal: Journal, diagnostics: MutableList<ReplayDiagnostic>): ReplayedRun {
        var state = unknownState()
        var started: ReplayEvidence? = null
        var normalStop = false
        var closed = false
        var clockAnomaly = false
        var highSequence = 0L
        var unconfirmed = linkedSetOf<String>()
        val pending = linkedSetOf<String>()
        val evidence = mutableListOf<ReplayEvidence>()
        val points = mutableListOf<ReplayPoint>()
        val gaps = mutableListOf<ReplayGap>()

        fun point(ms: Long, reason: String) {
            val activity = UnifiedStateClassifier.classify(state)
            val publicState = if (activity != ActivityClass.ACTIVE && state.window == WindowDimension.PRESENT) {
                state.copy(windowApp = "", windowTitle = "")
            } else state
            val shownApp = if (activity == ActivityClass.ACTIVE) publicState.windowApp else null
            val shownTitle = if (activity == ActivityClass.ACTIVE) publicState.windowTitle else null
            val quality = buildSet {
                if (unconfirmed.isNotEmpty()) add("data_gap")
                if (clockAnomaly) add("wall_clock_anomaly")
                if (started == null) add("missing_start")
            }
            var reasons = listOf(reason)
            val prev = points.lastOrNull()
            if (prev != null && prev.elapsedMs == ms) {
                points.removeAt(points.lastIndex)
                reasons = (prev.reasons + reason).distinct()
            }
            val prior = points.lastOrNull()
            if (prior != null && prior.state == publicState && prior.qualityFlags == quality) return
            points += ReplayPoint(id, ms, publicState, activity, shownApp, shownTitle, quality, reasons)
        }
        fun cut(nextMs: Long?) {
            if (pending.isEmpty()) return
            val left = evidence.lastOrNull()?.elapsedMs
            gaps += ReplayGap(left, nextMs, pending.toList())
            pending.clear()
            state = unknownState()
            unconfirmed = linkedSetOf("window", "idle", "screen", "sleep")
            if (nextMs != null) point(left ?: nextMs, "data_gap")
        }
        fun report(code: String, ev: ReplayEvidence) { diagnostics += ReplayDiagnostic(ev.line, code, id, ev.sequence) }

        for (entry in journal.entries) {
            val row = entry.event
            if (row == null) {
                if (!closed) pending += entry.issue?.code ?: "invalid_record"
                continue
            }
            var ev = ReplayEvidence(entry.line, row.sequence, row.elapsedMs, row.timestamp, row.observedAt, row.eventType, row.source)
            if (closed) { report("after_stop", ev); continue }
            if (entry.line in journal.duplicates) continue
            if (row.sequence in journal.conflicts) {
                report("sequence_conflict", ev); pending += "sequence_conflict"; highSequence = maxOf(highSequence, row.sequence)
                if (row.eventType == "collector_stopped") closed = true
                continue
            }
            if (row.sequence <= highSequence) { report("sequence_regression", ev); pending += "sequence_regression"; continue }
            if (highSequence > 0 && row.sequence > highSequence + 1) { report("sequence_gap", ev); pending += "sequence_gap" }
            highSequence = row.sequence
            if (evidence.lastOrNull()?.let { row.elapsedMs < it.elapsedMs } == true) {
                report("elapsed_regression", ev); pending += "elapsed_regression"; continue
            }
            if (evidence.isEmpty() && row.eventType != "collector_started") {
                pending += "missing_start"
                report("missing_start", ev)
            }
            if (row.eventType == "collector_started") started = ev
            cut(row.elapsedMs)
            val expiry = state.windowExpiresMs
            if (expiry != null && expiry <= row.elapsedMs) {
                state = state.withWindow(WindowDimension.UNKNOWN, null, null, null, null)
                point(expiry, "window_expired")
            }
            val prevEv = evidence.lastOrNull()
            if (prevEv != null) {
                val deltaWall = wallMillis(row.observedAt, prevEv.observedAt)
                if (deltaWall < 0 || kotlin.math.abs(deltaWall - (row.elapsedMs - prevEv.elapsedMs)) > WALL_DRIFT_MS) {
                    clockAnomaly = true
                    point(row.elapsedMs, "wall_clock_anomaly")
                    report("wall_clock_anomaly", ev)
                }
            }
            when {
                row.eventType == "collector_stopped" -> { normalStop = true; closed = true }
                row.source != "collector" && row.current != false -> {
                    val before = state
                    try {
                        state = apply(row, state)
                        unconfirmed.remove(row.source)
                        val lostSource = row.eventType == "source_unavailable" && before != state
                        val lostWindow = before.windowObservedMs != null && state.windowObservedMs == null
                        if (lostSource || lostWindow || row.onLoad == true || row.eventType == "initial_window") {
                            ev = ev.copy(observationBoundary = true)
                        }
                    } catch (_: IllegalArgumentException) {
                        state = state.withWindow(WindowDimension.UNKNOWN, null, null, null, null)
                        unconfirmed += "window"
                        report("invalid_window_age", ev)
                    }
                }
                row.current == false -> report("noncurrent_window", ev)
            }
            point(row.elapsedMs, row.eventType)
            evidence += ev
        }
        cut(null)
        val cutoff = evidence.lastOrNull()
        if (evidence.isEmpty()) diagnostics += ReplayDiagnostic(journal.entries.firstOrNull()?.line ?: 0, "missing_start", id)
        if (!normalStop) diagnostics += ReplayDiagnostic(cutoff?.line ?: journal.entries.lastOrNull()?.line ?: 0, "open_run", id, cutoff?.sequence)
        return ReplayedRun(id, started, cutoff, normalStop, clockAnomaly, gaps, points, evidence)
    }

    private fun apply(row: Schema1EventRecord, old: UnifiedState): UnifiedState {
        if (row.source == "window") {
            if (row.current == false) return old
            if (row.eventType == "source_unavailable") return old.withWindow(WindowDimension.UNKNOWN, null, null, null, null)
            val status = when (row.state ?: if (row.eventType == "window_cleared") "none" else "present") {
                "present" -> WindowDimension.PRESENT
                "none" -> WindowDimension.ABSENT
                else -> WindowDimension.UNKNOWN
            }
            val age = wallMillis(row.observedAt, row.timestamp)
            val remain = WINDOW_TTL_MS - age
            require(age >= 0 && remain > 0) { "invalid window age" }
            return old.withWindow(status, row.app, row.title, row.elapsedMs, row.elapsedMs + remain)
        }
        val isUnavailable = row.eventType == "source_unavailable"
        val value = when (row.source) {
            "idle" -> when { isUnavailable -> IdleDimension.UNKNOWN; row.eventType == "idle_started" -> IdleDimension.IDLE; row.eventType == "idle_ended" -> IdleDimension.ACTIVE; row.state == "idle" -> IdleDimension.IDLE; row.state == "active" -> IdleDimension.ACTIVE; else -> IdleDimension.UNKNOWN }
            "screen" -> when { isUnavailable -> ScreenDimension.UNKNOWN; row.eventType == "screen_locked" -> ScreenDimension.LOCKED; row.eventType == "screen_unlocked" -> ScreenDimension.UNLOCKED; row.state == "locked" -> ScreenDimension.LOCKED; row.state == "unlocked" -> ScreenDimension.UNLOCKED; else -> ScreenDimension.UNKNOWN }
            "sleep" -> when { isUnavailable -> SleepDimension.UNKNOWN; row.eventType == "system_suspended" -> SleepDimension.PREPARING; row.eventType == "system_resumed" -> SleepDimension.AWAKE; row.state == "preparing" -> SleepDimension.PREPARING; row.state == "awake" -> SleepDimension.AWAKE; else -> SleepDimension.UNKNOWN }
            else -> return old
        }
        if (isUnavailable) return when (row.source) {
            "idle" -> old.copy(idle = value as IdleDimension)
            "screen" -> old.copy(screen = value as ScreenDimension)
            else -> old.copy(sleep = value as SleepDimension)
        }
        val isSnapshot = row.eventType == "source_snapshot"
        if (!isSnapshot) {
            val existing = when (row.source) {
                "idle" -> old.idle
                "screen" -> old.screen
                else -> old.sleep
            }
            if (existing == value) return old
        }
        return when (row.source) {
            "idle" -> old.copy(window = WindowDimension.UNKNOWN, idle = value as IdleDimension)
            "screen" -> old.copy(window = WindowDimension.UNKNOWN, screen = value as ScreenDimension)
            else -> old.copy(window = WindowDimension.UNKNOWN, sleep = value as SleepDimension)
        }
    }

    private fun wallMillis(later: String, earlier: String): Long =
        Duration.between(OffsetDateTime.parse(earlier), OffsetDateTime.parse(later)).toMillis()

    private fun unknownState() = UnifiedState(WindowDimension.UNKNOWN, IdleDimension.UNKNOWN, ScreenDimension.UNKNOWN, SleepDimension.UNKNOWN)
}

private fun UnifiedState.withWindow(
    window: WindowDimension, app: String?, title: String?, observedMs: Long?, expiresMs: Long?,
) = copy(window = window, windowApp = app, windowTitle = title, windowObservedMs = observedMs, windowExpiresMs = expiresMs)
