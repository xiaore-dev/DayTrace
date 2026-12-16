package org.daytrace.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.provider.BaseColumns

object EventContract {
    object EventEntry : BaseColumns {
        const val TABLE_NAME = "events"
        const val COLUMN_EVENT_TIME = "event_time"
        const val COLUMN_EVENT_TYPE = "event_type"
        const val COLUMN_PACKAGE = "package_name"
        const val COLUMN_OBSERVED_AT = "observed_at"
        const val COLUMN_SYNC_ID = "sync_id"
    }
    
    object SyncEntry : BaseColumns {
        const val TABLE_NAME = "syncs"
        const val COLUMN_SYNC_ID = "sync_id"
        const val COLUMN_QUERY_START = "query_start"
        const val COLUMN_QUERY_END = "query_end"
        const val COLUMN_OBSERVED_AT = "observed_at"
        const val COLUMN_STATUS = "status"
        const val COLUMN_EVENT_COUNT = "event_count"
    }
}

class EventDatabase(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {
    
    companion object {
        const val DATABASE_NAME = "daytrace.db"
        const val DATABASE_VERSION = 1
        
        private const val SQL_CREATE_EVENTS = """
            CREATE TABLE ${EventContract.EventEntry.TABLE_NAME} (
                ${BaseColumns._ID} INTEGER PRIMARY KEY,
                ${EventContract.EventEntry.COLUMN_EVENT_TIME} INTEGER NOT NULL,
                ${EventContract.EventEntry.COLUMN_EVENT_TYPE} TEXT NOT NULL,
                ${EventContract.EventEntry.COLUMN_PACKAGE} TEXT NOT NULL,
                ${EventContract.EventEntry.COLUMN_OBSERVED_AT} INTEGER NOT NULL,
                ${EventContract.EventEntry.COLUMN_SYNC_ID} TEXT NOT NULL
            )
        """
        
        private const val SQL_CREATE_SYNCS = """
            CREATE TABLE ${EventContract.SyncEntry.TABLE_NAME} (
                ${BaseColumns._ID} INTEGER PRIMARY KEY,
                ${EventContract.SyncEntry.COLUMN_SYNC_ID} TEXT NOT NULL,
                ${EventContract.SyncEntry.COLUMN_QUERY_START} INTEGER NOT NULL,
                ${EventContract.SyncEntry.COLUMN_QUERY_END} INTEGER NOT NULL,
                ${EventContract.SyncEntry.COLUMN_OBSERVED_AT} INTEGER NOT NULL,
                ${EventContract.SyncEntry.COLUMN_STATUS} TEXT NOT NULL,
                ${EventContract.SyncEntry.COLUMN_EVENT_COUNT} INTEGER NOT NULL
            )
        """
        
        private const val SQL_CREATE_INDEX = """
            CREATE INDEX idx_event_time ON ${EventContract.EventEntry.TABLE_NAME} 
            (${EventContract.EventEntry.COLUMN_EVENT_TIME})
        """
    }
    
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(SQL_CREATE_EVENTS)
        db.execSQL(SQL_CREATE_SYNCS)
        db.execSQL(SQL_CREATE_INDEX)
    }
    
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS ${EventContract.EventEntry.TABLE_NAME}")
        db.execSQL("DROP TABLE IF EXISTS ${EventContract.SyncEntry.TABLE_NAME}")
        onCreate(db)
    }
}
