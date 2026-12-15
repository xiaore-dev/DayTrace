package org.daytrace.core

data class ActivitySession(
    val runId: String,
    val startElapsedMs: Long,
    val endElapsedMs: Long,
    val state: ActivityClass,
    val app: String?,
    val title: String?,
    val qualityFlags: Set<String>,
) {
    val durationMs: Long get() = endElapsedMs - startElapsedMs
}

data class ReplayedRunSessions(val run: ReplayedRun, val sessions: List<ActivitySession>)
data class SessionOutput(val runs: List<ReplayedRunSessions>, val diagnostics: List<ReplayDiagnostic>) {
    val sessions: List<ActivitySession> get() = runs.flatMap { it.sessions }
}

/** Builds half-open, integer-millisecond activity intervals from one Replay output. */
object SessionBuilder {
    fun build(replay: ReplayOutput): SessionOutput {
        val anomalyCuts = replay.diagnostics.mapNotNull { diagnostic ->
            if (diagnostic.code !in setOf("wall_clock_anomaly", "invalid_window_age")) return@mapNotNull null
            val matching = replay.runs.firstOrNull { it.runId == diagnostic.runId }?.evidence
                ?.firstOrNull { it.line == diagnostic.line }
            if (matching == null) null else diagnostic.runId!! to matching.elapsedMs
        }.groupBy({ it.first }, { it.second })
        val batches = replay.runs.map { run ->
            ReplayedRunSessions(run, buildRun(run, anomalyCuts[run.runId].orEmpty().toSet()))
        }
        return SessionOutput(batches, replay.diagnostics)
    }

    private fun buildRun(run: ReplayedRun, anomalyCuts: Set<Long>): List<ActivitySession> {
        val cutoff = run.cutoff ?: return emptyList()
        if (run.points.isEmpty()) return emptyList()
        require(run.started == null || run.points.first().elapsedMs == run.started.elapsedMs) { "invalid replay start boundary" }
        val barriers = linkedSetOf<Long>()
        run.gaps.forEach { gap -> listOfNotNull(gap.afterMs, gap.beforeMs).forEach(barriers::add) }
        run.evidence.filter { it.observationBoundary }.forEach { barriers += it.elapsedMs }
        run.points.filter { "window_expired" in it.reasons }.forEach { barriers += it.elapsedMs }
        barriers += anomalyCuts
        val cuts = barriers.sorted()
        val sessions = mutableListOf<ActivitySession>()
        run.points.forEachIndexed { index, point ->
            val start = point.elapsedMs
            val end = run.points.getOrNull(index + 1)?.elapsedMs ?: cutoff.elapsedMs
            require(start >= 0 && start <= end && end <= cutoff.elapsedMs) { "invalid replay time bounds" }
            if (start == end) return@forEachIndexed
            val inside = cuts.filter { it > start && it < end }
            val boundaries = listOf(start) + inside + end
            boundaries.zipWithNext().forEach { (left, right) ->
                if (left == right) return@forEach
                val previous = sessions.lastOrNull()
                if (previous != null && left !in barriers && previous.endElapsedMs == left &&
                    previous.state == point.activity && previous.app == point.app && previous.title == point.title &&
                    previous.qualityFlags == point.qualityFlags
                ) {
                    sessions[sessions.lastIndex] = previous.copy(endElapsedMs = right)
                } else {
                    sessions += ActivitySession(run.runId, left, right, point.activity, point.app, point.title, point.qualityFlags)
                }
            }
        }
        return sessions
    }
}
