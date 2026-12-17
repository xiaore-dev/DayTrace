package org.daytrace.android.data

import android.content.Context

/**
 * 应用依赖容器
 * 
 * 提供单例 Repository，确保所有 ViewModel 共享同一数据访问实例。
 * 
 * 使用方式：
 * ```kotlin
 * val repository = AppContainer.getRepository(context)
 * ```
 */
object AppContainer {
    
    @Volatile
    private var repositoryInstance: ActivityRepository? = null
    
    /**
     * 获取 Repository 单例
     * 
     * 使用 Application Context 避免内存泄漏。
     * 线程安全的双重检查锁定。
     */
    fun getRepository(context: Context): ActivityRepository {
        return repositoryInstance ?: synchronized(this) {
            repositoryInstance ?: ActivityRepository(context.applicationContext).also {
                repositoryInstance = it
            }
        }
    }
    
    /**
     * 仅用于测试：重置 Repository 实例
     */
    fun resetForTesting() {
        synchronized(this) {
            repositoryInstance = null
        }
    }
}
