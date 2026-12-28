package com.example.devicemonitorv2.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        RecordingSessionEntity::class,
        TelemetrySampleEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao

    companion object {
        private const val DATABASE_NAME = "device_monitor_db"

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE recording_sessions ADD COLUMN isInProgress INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recording_sessions ADD COLUMN onePercentLowFps INTEGER")
                db.execSQL("ALTER TABLE recording_sessions ADD COLUMN avgFrameTimeMs REAL")
                db.execSQL("ALTER TABLE recording_sessions ADD COLUMN avgPowerWatts REAL")
                db.execSQL("ALTER TABLE recording_sessions ADD COLUMN peakPowerWatts REAL")
                db.execSQL("ALTER TABLE telemetry_samples ADD COLUMN frameTimeMs REAL")
                db.execSQL("ALTER TABLE telemetry_samples ADD COLUMN onePercentLowFps INTEGER")
                db.execSQL("ALTER TABLE telemetry_samples ADD COLUMN powerWatts REAL")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME,
                )
                    .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigrationFrom(dropAllTables = true, 1)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
