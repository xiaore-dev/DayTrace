package org.daytrace.android

// ============================================================================
// Android 事件处理管道
// 
// 数据流：
// UsageEvents → RawUsageEventStore → AndroidEventProcessor → ActivitySession/ActivitySummary
//
// 设计原则：
// 1. 保持原始事件可追溯
// 2. 不伪造缺失数据
// 3. 重复处理结果一致
// 4. UI 和日报使用同一套统计
// ============================================================================

// ============================================================================
// 第一层：标准化事件
// ============================================================================

data class AndroidStandardEvent(
    val eventId: String,
    val timestampMs: Long,
    val eventType: AndroidEventType,
    val packageName: String?,
    val className: String?,
    val syncId: String,
    val observedAtMs: Long,
)

enum class AndroidEventType {
    ACTIVITY_RESUMED,
    ACTIVITY_PAUSED,
    ACTIVITY_STOPPED,
    KEYGUARD_SHOWN,
    KEYGUARD_HIDDEN,
    SCREEN_INTERACTIVE,
    SCREEN_NON_INTERACTIVE,
    USER_INTERACTION,
    DEVICE_STARTUP,
    DEVICE_SHUTDOWN,
    COLLECTION_STARTED,
    COLLECTION_STOPPED,
    COLLECTION_GAP,
}

// ============================================================================
// 第二层：活动状态
// ============================================================================

enum class ActivityState {
    ACTIVE,
    IDLE,
    LOCKED,
    UNKNOWN,
}

data class StateTransition(
    val timestampMs: Long,
    val state: ActivityState,
    val packageName: String?,
    val evidence: AndroidStandardEvent?,
    val confidence: Confidence,
)

enum class Confidence {
    HIGH,
    MEDIUM,
    LOW,
}

// ============================================================================
// 第三层：活动区间
// ============================================================================

data class AndroidActivitySession(
    val startMs: Long,
    val endMs: Long,
    val state: ActivityState,
    val packageName: String?,
    val eventCount: Int,
    val confidence: Confidence,
) {
    val durationMs: Long get() = endMs - startMs
}

// ============================================================================
// 第四层：统计结果
// ============================================================================

data class AndroidActivitySummary(
    val totalEvents: Int,
    val sessions: List<AndroidActivitySession>,
    val activeMs: Long,
    val idleMs: Long,
    val lockedMs: Long,
    val unknownMs: Long,
    val startTimeMs: Long?,
    val endTimeMs: Long?,
    val coverageMs: Long,
    val applications: List<AndroidAppUsage>,
    val highConfidenceRatio: Double,
) {
    val classifiedMs: Long get() = activeMs + idleMs + lockedMs
}

data class AndroidAppUsage(
    val packageName: String,
    val durationMs: Long,
    val sessionCount: Int,
    val confidence: Confidence,
)

// ============================================================================
// 处理引擎
// ============================================================================

object AndroidEventProcessor {
    
    fun process(events: List<AndroidStandardEvent>): AndroidActivitySummary {
        if (events.isEmpty()) {
            return emptySummary()
        }
        
        val sortedEvents = events.sortedBy { it.timestampMs }
        val transitions = computeStateTransitions(sortedEvents)
        val sessions = buildSessions(transitions, sortedEvents)
        return computeSummary(sessions, sortedEvents)
    }
    
    private fun computeStateTransitions(events: List<AndroidStandardEvent>): List<StateTransition> {
        val transitions = mutableListOf<StateTransition>()
        
        var currentState = ActivityState.UNKNOWN
        var currentConfidence = Confidence.LOW
        var currentPackage: String? = null
        var screenOn = false
        var keyguardShown = false
        var lastActivityPackage: String? = null
        
        transitions.add(StateTransition(
            timestampMs = events.first().timestampMs,
            state = currentState,
            packageName = null,
            evidence = null,
            confidence = currentConfidence,
        ))
        
        for (event in events) {
            var newState = currentState
            var newConfidence = currentConfidence
            var newPackage = currentPackage
            
            when (event.eventType) {
                AndroidEventType.KEYGUARD_SHOWN -> {
                    keyguardShown = true
                    newState = ActivityState.LOCKED
                    newConfidence = Confidence.HIGH
                    newPackage = null
                }
                AndroidEventType.KEYGUARD_HIDDEN -> {
                    keyguardShown = false
                    newState = when {
                        screenOn && lastActivityPackage != null -> ActivityState.ACTIVE
                        screenOn -> ActivityState.IDLE
                        else -> ActivityState.UNKNOWN
                    }
                    newConfidence = Confidence.MEDIUM
                    newPackage = lastActivityPackage
                }
                AndroidEventType.SCREEN_INTERACTIVE -> {
                    screenOn = true
                    if (!keyguardShown) {
                        if (lastActivityPackage != null) {
                            newState = ActivityState.ACTIVE
                            newPackage = lastActivityPackage
                        } else {
                            newState = ActivityState.IDLE
                        }
                        newConfidence = Confidence.MEDIUM
                    }
                }
                AndroidEventType.SCREEN_NON_INTERACTIVE -> {
                    screenOn = false
                    if (!keyguardShown) {
                        newState = ActivityState.IDLE
                        newConfidence = Confidence.HIGH
                        newPackage = null
                    }
                }
                AndroidEventType.ACTIVITY_RESUMED -> {
                    lastActivityPackage = event.packageName
                    if (!keyguardShown && screenOn) {
                        newState = ActivityState.ACTIVE
                        newPackage = event.packageName
                        newConfidence = Confidence.HIGH
                    } else if (!keyguardShown && !screenOn) {
                        newState = ActivityState.UNKNOWN
                        newConfidence = Confidence.LOW
                    }
                }
                AndroidEventType.ACTIVITY_PAUSED, AndroidEventType.ACTIVITY_STOPPED -> {
                    if (currentState == ActivityState.ACTIVE && event.packageName == currentPackage) {
                        newState = ActivityState.UNKNOWN
                        newConfidence = Confidence.LOW
                        newPackage = null
                    }
                }
                AndroidEventType.USER_INTERACTION -> {
                    if (!keyguardShown && screenOn) {
                        newState = ActivityState.ACTIVE
                        newPackage = event.packageName ?: currentPackage
                        newConfidence = Confidence.HIGH
                    }
                }
                AndroidEventType.DEVICE_STARTUP -> {
                    newState = ActivityState.UNKNOWN
                    newConfidence = Confidence.LOW
                    newPackage = null
                    screenOn = false
                    keyguardShown = false
                }
                AndroidEventType.DEVICE_SHUTDOWN -> {
                    newState = ActivityState.UNKNOWN
                    newConfidence = Confidence.LOW
                    newPackage = null
                }
                else -> { }
            }
            
            if (newState != currentState || newPackage != currentPackage) {
                transitions.add(StateTransition(
                    timestampMs = event.timestampMs,
                    state = newState,
                    packageName = newPackage,
                    evidence = event,
                    confidence = newConfidence,
                ))
            }
            
            currentState = newState
            currentConfidence = newConfidence
            currentPackage = newPackage
        }
        
        return transitions
    }
    
    private fun buildSessions(
        transitions: List<StateTransition>,
        events: List<AndroidStandardEvent>
    ): List<AndroidActivitySession> {
        if (transitions.isEmpty()) return emptyList()
        
        val sessions = mutableListOf<AndroidActivitySession>()
        val endTime = events.last().timestampMs
        
        for (i in transitions.indices) {
            val current = transitions[i]
            val next = transitions.getOrNull(i + 1)
            val sessionEnd = next?.timestampMs ?: endTime
            
            if (sessionEnd > current.timestampMs) {
                val eventCount = events.count { 
                    it.timestampMs >= current.timestampMs && it.timestampMs < sessionEnd 
                }
                
                sessions.add(AndroidActivitySession(
                    startMs = current.timestampMs,
                    endMs = sessionEnd,
                    state = current.state,
                    packageName = current.packageName,
                    eventCount = eventCount,
                    confidence = current.confidence,
                ))
            }
        }
        
        return sessions
    }
    
    private fun computeSummary(
        sessions: List<AndroidActivitySession>,
        events: List<AndroidStandardEvent>
    ): AndroidActivitySummary {
        var activeMs = 0L
        var idleMs = 0L
        var lockedMs = 0L
        var unknownMs = 0L
        var highConfidenceMs = 0L
        
        val appDurations = mutableMapOf<String, Long>()
        val appSessions = mutableMapOf<String, Int>()
        
        for (session in sessions) {
            when (session.state) {
                ActivityState.ACTIVE -> {
                    activeMs += session.durationMs
                    session.packageName?.let { pkg ->
                        appDurations[pkg] = (appDurations[pkg] ?: 0L) + session.durationMs
                        appSessions[pkg] = (appSessions[pkg] ?: 0) + 1
                    }
                }
                ActivityState.IDLE -> idleMs += session.durationMs
                ActivityState.LOCKED -> lockedMs += session.durationMs
                ActivityState.UNKNOWN -> unknownMs += session.durationMs
            }
            
            if (session.confidence == Confidence.HIGH) {
                highConfidenceMs += session.durationMs
            }
        }
        
        val coverageMs = activeMs + idleMs + lockedMs + unknownMs
        val highConfidenceRatio = if (coverageMs > 0) highConfidenceMs.toDouble() / coverageMs else 0.0
        
        val applications = appDurations.entries
            .sortedByDescending { it.value }
            .map { (pkg, duration) ->
                AndroidAppUsage(
                    packageName = pkg,
                    durationMs = duration,
                    sessionCount = appSessions[pkg] ?: 0,
                    confidence = Confidence.HIGH,
                )
            }
        
        return AndroidActivitySummary(
            totalEvents = events.size,
            sessions = sessions,
            activeMs = activeMs,
            idleMs = idleMs,
            lockedMs = lockedMs,
            unknownMs = unknownMs,
            startTimeMs = events.firstOrNull()?.timestampMs,
            endTimeMs = events.lastOrNull()?.timestampMs,
            coverageMs = coverageMs,
            applications = applications,
            highConfidenceRatio = highConfidenceRatio,
        )
    }
    
    private fun emptySummary(): AndroidActivitySummary = AndroidActivitySummary(
        totalEvents = 0,
        sessions = emptyList(),
        activeMs = 0L,
        idleMs = 0L,
        lockedMs = 0L,
        unknownMs = 0L,
        startTimeMs = null,
        endTimeMs = null,
        coverageMs = 0L,
        applications = emptyList(),
        highConfidenceRatio = 0.0,
    )
}
