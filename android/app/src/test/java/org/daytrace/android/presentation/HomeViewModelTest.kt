package org.daytrace.android.presentation

import org.junit.Assert.*
import org.junit.Test

/**
 * HomeViewModel 单元测试
 * 
 * 注意：由于 ViewModel 依赖 Application Context，
 * 完整的集成测试需要在 Android 测试环境中运行。
 * 这里只测试 UiState 的属性计算。
 */
class HomeViewModelTest {
    
    @Test
    fun homeUiState_defaultValues_areCorrect() {
        val state = HomeUiState()
        
        // 默认值：正在加载中
        assertTrue(state.isLoading)
        assertNull(state.summary)
        assertNull(state.errorMessage)
        assertFalse(state.isSyncing)
        assertNull(state.syncMessage)
        assertFalse(state.hasPermission)
        assertFalse(state.hasData)
        assertEquals(0L, state.coverageMs)
        assertEquals(0L, state.activeMs)
        assertEquals(0L, state.idleMs)
        assertEquals(0L, state.lockedMs)
        assertEquals(0L, state.unknownMs)
        assertTrue(state.applications.isEmpty())
        assertTrue(state.sessions.isEmpty())
        assertEquals(0.0, state.highConfidenceRatio, 0.001)
    }
    
    @Test
    fun homeUiState_loadingFalse_setsCorrectState() {
        val state = HomeUiState(isLoading = false)
        assertFalse(state.isLoading)
    }
    
    @Test
    fun timelineUiState_defaultValues_areCorrect() {
        val state = TimelineUiState()
        
        assertTrue(state.isLoading)
        assertTrue(state.sessions.isEmpty())
        assertNull(state.errorMessage)
    }
    
    @Test
    fun appsUiState_defaultValues_areCorrect() {
        val state = AppsUiState()
        
        assertTrue(state.isLoading)
        assertTrue(state.applications.isEmpty())
        assertNull(state.errorMessage)
    }
    
    @Test
    fun reportsUiState_defaultValues_areCorrect() {
        val state = ReportsUiState()
        
        assertTrue(state.isLoading)
        assertNull(state.reportText)
        assertNull(state.errorMessage)
        assertFalse(state.isGenerating)
    }
}
