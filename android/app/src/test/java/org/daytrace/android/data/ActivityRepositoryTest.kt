package org.daytrace.android.data

import org.junit.Assert.*
import org.junit.Test

/**
 * ActivityRepository 单元测试
 * 
 * 注意：由于 Repository 依赖 Android Context，
 * 完整的集成测试需要在 Android 测试环境中运行。
 */
class ActivityRepositoryTest {
    
    @Test
    fun formatDuration_lessThanOneSecond_returnsLessThanOneSecond() {
        val result = ActivityRepository.formatDuration(500)
        assertEquals("<1秒", result)
    }
    
    @Test
    fun formatDuration_oneSecond_returnsOneSecond() {
        val result = ActivityRepository.formatDuration(1000)
        assertEquals("1秒", result)
    }
    
    @Test
    fun formatDuration_oneMinute_returnsOneMinute() {
        val result = ActivityRepository.formatDuration(60000)
        assertEquals("1分钟", result)
    }
    
    @Test
    fun formatDuration_oneHour_returnsOneHourOneMinute() {
        val result = ActivityRepository.formatDuration(3600000)
        assertEquals("1小时0分钟", result)
    }
    
    @Test
    fun formatDuration_oneHourOneMinute_returnsCorrectFormat() {
        val result = ActivityRepository.formatDuration(3660000)
        assertEquals("1小时1分钟", result)
    }
    
    @Test
    fun formatPercent_zeroDenominator_returnsZeroPercent() {
        val result = ActivityRepository.formatPercent(100, 0)
        assertEquals("0%", result)
    }
    
    @Test
    fun formatPercent_half_returns50Percent() {
        val result = ActivityRepository.formatPercent(50, 100)
        assertEquals("50%", result)
    }
    
    @Test
    fun formatPercent_full_returns100Percent() {
        val result = ActivityRepository.formatPercent(100, 100)
        assertEquals("100%", result)
    }
}
