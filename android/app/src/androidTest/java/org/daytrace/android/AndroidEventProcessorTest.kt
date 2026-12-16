package org.daytrace.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android 事件处理器测试
 * 
 * 测试覆盖：
 * 1. 正常应用切换（含屏幕状态）
 * 2. 同应用多个 Activity
 * 3. 缺失 PAUSED
 * 4. 锁屏状态优先级
 * 5. 屏幕熄灭导致 IDLE
 * 6. 解锁后状态恢复
 * 7. 用户交互确认活跃
 * 8. 缺少屏幕信息时保持 UNKNOWN
 * 9. 重复处理一致性
 * 10. 时长守恒
 * 11. 空数据
 * 12. 高置信度计算
 */
@RunWith(AndroidJUnit4::class)
class AndroidEventProcessorTest {
    
    // ========================================================================
    // 测试 1: 正常应用切换（含屏幕状态）
    // ========================================================================
    
    @Test
    fun normalAppSwitch_withScreenOn_calculatesCorrectDurations() {
        val events = listOf(
            // 初始化：屏幕亮起
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            // app1 使用 5 秒
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"),
            createEvent(6000, "ACTIVITY_PAUSED", "com.app1"),
            // app2 使用 10 秒
            createEvent(6000, "ACTIVITY_RESUMED", "com.app2"),
            createEvent(16000, "ACTIVITY_PAUSED", "com.app2"),
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        assertEquals(6, summary.totalEvents)
        
        // 应用时长验证
        assertEquals(2, summary.applications.size)
        val app1 = summary.applications.find { it.packageName == "com.app1" }
        val app2 = summary.applications.find { it.packageName == "com.app2" }
        assertEquals(5000L, app1?.durationMs)
        assertEquals(10000L, app2?.durationMs)
    }
    
    // ========================================================================
    // 测试 2: 同应用多个 Activity（不应切换应用）
    // ========================================================================
    
    @Test
    fun sameAppMultipleActivities_doesNotSwitchApp() {
        val events = listOf(
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"),
            createEvent(6000, "ACTIVITY_RESUMED", "com.app1"), // 同应用另一个 Activity
            createEvent(11000, "ACTIVITY_PAUSED", "com.app1"),
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // 应该是一个应用的使用时长
        assertEquals(1, summary.applications.size)
        assertEquals(10000L, summary.applications.first().durationMs)
    }
    
    // ========================================================================
    // 测试 3: 缺失 PAUSED（使用下一个事件推断）
    // ========================================================================
    
    @Test
    fun missingPaused_infersFromNextEvent() {
        val events = listOf(
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"),
            // 缺少 PAUSED
            createEvent(11000, "ACTIVITY_RESUMED", "com.app2"), // 切换到 app2
            createEvent(21000, "ACTIVITY_PAUSED", "com.app2"),
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // app1 使用时长应该推断为 10 秒
        val app1 = summary.applications.find { it.packageName == "com.app1" }
        assertEquals(10000L, app1?.durationMs)
    }
    
    // ========================================================================
    // 测试 4: 锁屏状态优先级
    // ========================================================================
    
    @Test
    fun keyguardOverridesActivityState() {
        val events = listOf(
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"),
            createEvent(6000, "KEYGUARD_SHOWN", ""),
            // 锁屏期间的 RESUMED 不应计入 ACTIVE
            createEvent(11000, "ACTIVITY_RESUMED", "com.app2"),
            createEvent(16000, "KEYGUARD_HIDDEN", ""),
            createEvent(21000, "ACTIVITY_RESUMED", "com.app3"),
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // 锁屏期间应该是 LOCKED 状态
        assertTrue("应该有锁屏时间", summary.lockedMs > 0)
        
        // 锁屏期间的 app2 RESUMED 不应计入应用使用
        val app2 = summary.applications.find { it.packageName == "com.app2" }
        assertEquals("锁屏时的应用不应计入", null, app2)
    }
    
    // ========================================================================
    // 测试 5: 屏幕熄灭导致 IDLE
    // ========================================================================
    
    @Test
    fun screenOffCausesIdle() {
        val events = listOf(
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"),
            createEvent(6000, "SCREEN_NON_INTERACTIVE", ""),
            createEvent(16000, "SCREEN_INTERACTIVE", ""),
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // 屏幕熄灭期间应该是 IDLE
        assertTrue("应该有空闲时间", summary.idleMs > 0)
        assertEquals(10000L, summary.idleMs) // 6s 到 16s
    }
    
    // ========================================================================
    // 测试 6: 解锁后状态恢复
    // ========================================================================
    
    @Test
    fun afterUnlock_resumesActivityIfAppResumed() {
        val events = listOf(
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"),
            createEvent(6000, "KEYGUARD_SHOWN", ""),
            createEvent(11000, "KEYGUARD_HIDDEN", ""),
            // 解锁后 app1 仍在前台（通过 lastActivityPackage 记住）
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // 解锁后应该恢复 ACTIVE（如果应用仍在）
        assertTrue("应该有活跃时间", summary.activeMs > 0)
        
        // app1 应该有解锁后的时间
        val app1 = summary.applications.find { it.packageName == "com.app1" }
        assertTrue("app1 应该有使用时间", (app1?.durationMs ?: 0) > 0)
    }
    
    // ========================================================================
    // 测试 7: 用户交互确认活跃
    // ========================================================================
    
    @Test
    fun userInteractionConfirmsActive() {
        val events = listOf(
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            // 无 RESUMED，但有用户交互
            createEvent(5000, "USER_INTERACTION", "com.app1"),
            createEvent(10000, "USER_INTERACTION", "com.app1"),
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // 用户交互应该产生 ACTIVE 状态
        assertTrue("用户交互应产生活跃时间", summary.activeMs > 0)
    }
    
    // ========================================================================
    // 测试 8: 缺少屏幕信息时保持 UNKNOWN
    // ========================================================================
    
    @Test
    fun missingScreenInfo_staysUnknown() {
        val events = listOf(
            // 只有 RESUMED，没有屏幕状态
            createEvent(0, "ACTIVITY_RESUMED", "com.app1"),
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // 初始状态应该是 UNKNOWN（不知道屏幕是否亮）
        assertTrue("缺少屏幕信息时应该有未知时间", summary.unknownMs > 0)
        assertEquals("不应该有活跃时间", 0L, summary.activeMs)
    }
    
    // ========================================================================
    // 测试 9: 重复处理一致性
    // ========================================================================
    
    @Test
    fun repeatedProcessing_producesSameResult() {
        val events = listOf(
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"),
            createEvent(6000, "ACTIVITY_PAUSED", "com.app1"),
            createEvent(6000, "ACTIVITY_RESUMED", "com.app2"),
            createEvent(11000, "ACTIVITY_PAUSED", "com.app2"),
        )
        
        val summary1 = AndroidEventProcessor.process(events)
        val summary2 = AndroidEventProcessor.process(events)
        
        assertEquals(summary1.activeMs, summary2.activeMs)
        assertEquals(summary1.applications.size, summary2.applications.size)
        assertEquals(summary1.sessions.size, summary2.sessions.size)
    }
    
    // ========================================================================
    // 测试 10: 时长守恒
    // ========================================================================
    
    @Test
    fun durationConservation() {
        val events = listOf(
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"),
            createEvent(6000, "SCREEN_NON_INTERACTIVE", ""),
            createEvent(11000, "SCREEN_INTERACTIVE", ""),
            createEvent(16000, "KEYGUARD_SHOWN", ""),
            createEvent(21000, "KEYGUARD_HIDDEN", ""),
            createEvent(26000, "ACTIVITY_PAUSED", "com.app1"),
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // 总覆盖时间应该等于各状态时间之和
        val total = summary.activeMs + summary.idleMs + summary.lockedMs + summary.unknownMs
        assertEquals("时长守恒检查", summary.coverageMs, total)
    }
    
    // ========================================================================
    // 测试 11: 没有事件时返回空结果
    // ========================================================================
    
    @Test
    fun emptyEvents_returnsEmptySummary() {
        val summary = AndroidEventProcessor.process(emptyList())
        
        assertEquals(0, summary.totalEvents)
        assertEquals(0L, summary.coverageMs)
        assertEquals(0L, summary.activeMs)
        assertTrue(summary.sessions.isEmpty())
        assertTrue(summary.applications.isEmpty())
    }
    
    // ========================================================================
    // 测试 12: 高置信度计算
    // ========================================================================
    
    @Test
    fun highConfidenceCalculated() {
        val events = listOf(
            createEvent(0, "SCREEN_INTERACTIVE", ""),
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"),
            createEvent(11000, "ACTIVITY_PAUSED", "com.app1"),
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // 确定的事件应该产生高置信度
        assertTrue("应该有高置信度比例", summary.highConfidenceRatio > 0.5)
    }
    
    // ========================================================================
    // 测试 13: 屏幕熄灭后的 RESUMED 不产生 ACTIVE
    // ========================================================================
    
    @Test
    fun resumedWhileScreenOff_notActive() {
        val events = listOf(
            createEvent(0, "SCREEN_NON_INTERACTIVE", ""),
            createEvent(1000, "ACTIVITY_RESUMED", "com.app1"), // 屏幕熄灭时的 RESUMED
        )
        
        val summary = AndroidEventProcessor.process(events)
        
        // 屏幕熄灭时的 RESUMED 不应产生 ACTIVE
        assertEquals("屏幕熄灭时RESUMED不应产生活跃时间", 0L, summary.activeMs)
        assertTrue("应该是IDLE或UNKNOWN", summary.idleMs > 0 || summary.unknownMs > 0)
    }
    
    // ========================================================================
    // 辅助方法
    // ========================================================================
    
    private fun createEvent(
        timestampMs: Long,
        eventType: String,
        packageName: String,
        syncId: String = "test-sync"
    ): AndroidStandardEvent {
        val type = when (eventType) {
            "ACTIVITY_RESUMED" -> AndroidEventType.ACTIVITY_RESUMED
            "ACTIVITY_PAUSED" -> AndroidEventType.ACTIVITY_PAUSED
            "ACTIVITY_STOPPED" -> AndroidEventType.ACTIVITY_STOPPED
            "KEYGUARD_SHOWN" -> AndroidEventType.KEYGUARD_SHOWN
            "KEYGUARD_HIDDEN" -> AndroidEventType.KEYGUARD_HIDDEN
            "SCREEN_INTERACTIVE" -> AndroidEventType.SCREEN_INTERACTIVE
            "SCREEN_NON_INTERACTIVE" -> AndroidEventType.SCREEN_NON_INTERACTIVE
            "USER_INTERACTION" -> AndroidEventType.USER_INTERACTION
            "DEVICE_STARTUP" -> AndroidEventType.DEVICE_STARTUP
            "DEVICE_SHUTDOWN" -> AndroidEventType.DEVICE_SHUTDOWN
            else -> AndroidEventType.ACTIVITY_RESUMED
        }
        
        return AndroidStandardEvent(
            eventId = "test-${timestampMs}",
            timestampMs = timestampMs,
            eventType = type,
            packageName = packageName.takeIf { it.isNotBlank() },
            className = null,
            syncId = syncId,
            observedAtMs = timestampMs + 100,
        )
    }
}
