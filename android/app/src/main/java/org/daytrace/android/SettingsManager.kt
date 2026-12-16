package org.daytrace.android

import android.content.Context

data class AppSettings(
    val collectionIntervalMs: Long,
    val ollamaBaseUrl: String,
    val ollamaModel: String,
    val maxEventsDisplay: Int
)

object SettingsManager {
    private const val PREFS_NAME = "daytrace_settings"
    private const val KEY_COLLECTION_INTERVAL = "collection_interval_ms"
    private const val KEY_OLLAMA_BASE_URL = "ollama_base_url"
    private const val KEY_OLLAMA_MODEL = "ollama_model"
    private const val KEY_MAX_EVENTS_DISPLAY = "max_events_display"
    
    private const val DEFAULT_COLLECTION_INTERVAL = 60_000L
    private const val DEFAULT_OLLAMA_URL = "http://10.0.2.2:11434" // Android 模拟器访问主机
    private const val DEFAULT_OLLAMA_MODEL = "llama3.2"
    private const val DEFAULT_MAX_EVENTS = 200
    
    fun getSettings(context: Context): AppSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AppSettings(
            collectionIntervalMs = prefs.getLong(KEY_COLLECTION_INTERVAL, DEFAULT_COLLECTION_INTERVAL),
            ollamaBaseUrl = prefs.getString(KEY_OLLAMA_BASE_URL, DEFAULT_OLLAMA_URL) ?: DEFAULT_OLLAMA_URL,
            ollamaModel = prefs.getString(KEY_OLLAMA_MODEL, DEFAULT_OLLAMA_MODEL) ?: DEFAULT_OLLAMA_MODEL,
            maxEventsDisplay = prefs.getInt(KEY_MAX_EVENTS_DISPLAY, DEFAULT_MAX_EVENTS)
        )
    }
    
    fun saveCollectionInterval(context: Context, intervalMs: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putLong(KEY_COLLECTION_INTERVAL, intervalMs).apply()
    }
    
    fun saveOllamaConfig(context: Context, baseUrl: String, model: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_OLLAMA_BASE_URL, baseUrl)
            .putString(KEY_OLLAMA_MODEL, model)
            .apply()
    }
}
