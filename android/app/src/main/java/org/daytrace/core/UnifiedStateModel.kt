package org.daytrace.core

enum class WindowDimension { PRESENT, ABSENT, UNKNOWN }

enum class IdleDimension { ACTIVE, IDLE, UNKNOWN }

enum class ScreenDimension { UNLOCKED, LOCKED, UNKNOWN }

enum class SleepDimension { AWAKE, PREPARING, UNKNOWN }

enum class ActivityClass { ACTIVE, IDLE, LOCKED, SUSPENDED, UNKNOWN }

data class UnifiedState(
    val window: WindowDimension,
    val idle: IdleDimension,
    val screen: ScreenDimension,
    val sleep: SleepDimension,
    val windowApp: String? = null,
    val windowTitle: String? = null,
    val windowObservedMs: Long? = null,
    val windowExpiresMs: Long? = null,
)

/** Applies the v0.0.4 cross-platform activity classification precedence. */
object UnifiedStateClassifier {
    fun classify(state: UnifiedState): ActivityClass = when {
        state.sleep == SleepDimension.PREPARING -> ActivityClass.SUSPENDED
        state.sleep == SleepDimension.UNKNOWN -> ActivityClass.UNKNOWN
        state.screen == ScreenDimension.LOCKED -> ActivityClass.LOCKED
        state.screen == ScreenDimension.UNKNOWN -> ActivityClass.UNKNOWN
        state.idle == IdleDimension.IDLE -> ActivityClass.IDLE
        state.idle == IdleDimension.ACTIVE && state.window == WindowDimension.PRESENT -> ActivityClass.ACTIVE
        else -> ActivityClass.UNKNOWN
    }
}
