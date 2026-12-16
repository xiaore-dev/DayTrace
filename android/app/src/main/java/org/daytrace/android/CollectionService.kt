package org.daytrace.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.File

class CollectionService : Service() {
    companion object {
        const val TAG = "DayTraceService"
        const val CHANNEL_ID = "daytrace_collection"
        const val NOTIFICATION_ID = 1
        const val ACTION_START = "org.daytrace.android.START_COLLECTION"
        const val ACTION_STOP = "org.daytrace.android.STOP_COLLECTION"
        const val PREFS_NAME = "daytrace_prefs"
        const val KEY_SERVICE_ENABLED = "service_enabled"
        const val KEY_COLLECTION_INTERVAL_MS = "collection_interval_ms"
        const val DEFAULT_INTERVAL_MS = 60_000L
        
        fun isServiceEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SERVICE_ENABLED, false)
        }
        
        fun setServiceEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SERVICE_ENABLED, enabled).apply()
        }
        
        fun getCollectionInterval(context: Context): Long {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_COLLECTION_INTERVAL_MS, DEFAULT_INTERVAL_MS)
        }
    }
    
    private var eventStore: RawUsageEventStore? = null
    private var isCollecting = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    
    private val collectionRunnable = object : Runnable {
        override fun run() {
            if (isCollecting) {
                collectEvents()
                scheduleNextCollection()
            }
        }
    }
    
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        eventStore = RawUsageEventStore(File(filesDir, RawUsageEventStore.FILE_NAME))
        Log.i(TAG, "Service created")
    }
    
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCollection()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        startCollection()
        return START_STICKY
    }
    
    override fun onBind(intent: Intent?): IBinder? = null
    
    override fun onDestroy() {
        stopCollection()
        super.onDestroy()
    }
    
    private fun startCollection() {
        if (isCollecting) return
        isCollecting = true
        setServiceEnabled(this, true)
        startForegroundWithNotification()
        collectEvents()
        scheduleNextCollection()
    }
    
    private fun stopCollection() {
        isCollecting = false
        handler.removeCallbacks(collectionRunnable)
        setServiceEnabled(this, false)
    }
    
    private fun startForegroundWithNotification() {
        val notification = createNotification()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }
    
    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Activity Collection",
            NotificationManager.IMPORTANCE_LOW).apply {
            description = "Background collection of app usage events"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
    
    private fun createNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("DayTrace")
            .setContentText("Collecting app usage events")
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }
    
    private fun scheduleNextCollection() {
        handler.postDelayed(collectionRunnable, getCollectionInterval(this))
    }
    
    private fun collectEvents() {
        if (!MainActivity.hasUsageAccess(this)) {
            Log.w(TAG, "No Usage Access")
            return
        }
        
        try {
            val store = eventStore ?: return
            val endTime = System.currentTimeMillis()
            val startTime = endTime - getCollectionInterval(this)
            val candidates = MainActivity.queryUsageEvents(this, startTime, endTime)
            
            if (candidates.isNotEmpty()) {
                store.recordSync(true, startTime, endTime, System.currentTimeMillis(),
                    android.os.SystemClock.elapsedRealtime(), "read_success", candidates)
                Log.i(TAG, "Collected ${candidates.size} events")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Collection failed", e)
        }
    }
}
