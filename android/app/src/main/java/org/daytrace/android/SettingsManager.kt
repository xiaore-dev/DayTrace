package org.daytrace.android

import android.content.Context

data class AppSettings(
    val collectionIntervalMs: Long,
    val apiBaseUrl: String,
    val apiKey: String,
    val apiModel: String,
    val maxEventsDisplay: Int
)

object SettingsManager {
    private const val PREFS_NAME = "daytrace_settings"
    private const val KEY_COLLECTION_INTERVAL = "collection_interval_ms"
    private const val KEY_API_BASE_URL = "api_base_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_API_MODEL = "api_model"
    private const val KEY_MAX_EVENTS_DISPLAY = "max_events_display"
    
    private const val DEFAULT_COLLECTION_INTERVAL = 60_000L
    private const val DEFAULT_API_URL = "https://api.openai.com/v1"
    private const val DEFAULT_API_MODEL = "gpt-4o-mini"
    private const val DEFAULT_MAX_EVENTS = 200
    
    fun getSettings(context: Context): AppSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AppSettings(
            collectionIntervalMs = prefs.getLong(KEY_COLLECTION_INTERVAL, DEFAULT_COLLECTION_INTERVAL),
            apiBaseUrl = prefs.getString(KEY_API_BASE_URL, DEFAULT_API_URL) ?: DEFAULT_API_URL,
            apiKey = prefs.getString(KEY_API_KEY, "") ?: "",
            apiModel = prefs.getString(KEY_API_MODEL, DEFAULT_API_MODEL) ?: DEFAULT_API_MODEL,
            maxEventsDisplay = prefs.getInt(KEY_MAX_EVENTS_DISPLAY, DEFAULT_MAX_EVENTS)
        )
    }
    
    fun saveCollectionInterval(context: Context, intervalMs: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putLong(KEY_COLLECTION_INTERVAL, intervalMs).apply()
    }
    
    fun saveApiConfig(context: Context, baseUrl: String, apiKey: String, model: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_API_BASE_URL, baseUrl)
            .putString(KEY_API_KEY, apiKey)
            .putString(KEY_API_MODEL, model)
            .apply()
    }
}
