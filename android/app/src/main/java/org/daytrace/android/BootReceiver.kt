package org.daytrace.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "DayTraceBootReceiver"
    }
    
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            if (CollectionService.isServiceEnabled(context)) {
                Log.i(TAG, "Boot completed, starting collection service")
                val serviceIntent = Intent(context, CollectionService::class.java).apply {
                    action = CollectionService.ACTION_START
                }
                context.startForegroundService(serviceIntent)
            } else {
                Log.d(TAG, "Service not enabled, skipping auto-start")
            }
        }
    }
}
