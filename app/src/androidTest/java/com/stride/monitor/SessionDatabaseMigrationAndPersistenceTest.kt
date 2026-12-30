package com.stride.monitor

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.stride.monitor.data.local.AppDatabase
import com.stride.monitor.data.repository.DefaultSessionRepository
import com.stride.monitor.domain.model.TelemetrySample
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionDatabaseMigrationAndPersistenceTest {

    @Test
    fun migration2To3_preservesExistingSessionsAndMarksThemFinalized() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "test_migration_2_3.db"
        context.deleteDatabase(dbName)

        // Create a version-2 database matching the pre-migration schema.
        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `recording_sessions` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `startedAtMillis` INTEGER NOT NULL,
                                `endedAtMillis` INTEGER NOT NULL,
                                `sampleCount` INTEGER NOT NULL,
                                `avgFps` REAL NOT NULL,
                                `minFps` INTEGER NOT NULL,
                                `maxFps` INTEGER NOT NULL,
                                `minTempCelsius` REAL,
                                `maxTempCelsius` REAL,
                                `startBatteryPercent` INTEGER,
                                `endBatteryPercent` INTEGER,
                                `primaryApp` TEXT NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `telemetry_samples` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `sessionId` INTEGER NOT NULL,
                                `timestampMillis` INTEGER NOT NULL,
                                `fps` INTEGER NOT NULL,
                                `batteryPercent` INTEGER,
                                `batteryTempCelsius` REAL,
                                `foregroundApp` TEXT NOT NULL,
                                FOREIGN KEY(`sessionId`) REFERENCES `recording_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_telemetry_samples_sessionId` ON `telemetry_samples` (`sessionId`)",
                        )
                        db.execSQL(
                            """
                            INSERT INTO recording_sessions (
                                id, startedAtMillis, endedAtMillis, sampleCount, avgFps, minFps, maxFps,
                                minTempCelsius, maxTempCelsius, startBatteryPercent, endBatteryPercent, primaryApp
                            ) VALUES (1, 1000, 3000, 2, 55.0, 50, 60, 34.0, 35.0, 88, 87, 'com.legacy.app')
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO telemetry_samples (
                                sessionId, timestampMillis, fps, batteryPercent, batteryTempCelsius, foregroundApp
                            ) VALUES (1, 1000, 50, 88, 34.0, 'com.legacy.app'),
                                     (1, 3000, 60, 87, 35.0, 'com.legacy.app')
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        openHelper.writableDatabase.close()
        openHelper.close()

        val migratedDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5)
            .build()

        try {
            val repo = DefaultSessionRepository(migratedDb.sessionDao())
            val sessions = repo.observeSessions().first()
            assertEquals(1, sessions.size)
            assertEquals("com.legacy.app", sessions.single().primaryApp)
            assertEquals(2, sessions.single().sampleCount)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migration3To4_preservesExistingSessionsAndPersistsNewTelemetryMetrics() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "test_migration_3_4.db"
        context.deleteDatabase(dbName)

        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `recording_sessions` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `startedAtMillis` INTEGER NOT NULL,
                                `endedAtMillis` INTEGER NOT NULL,
                                `sampleCount` INTEGER NOT NULL,
                                `avgFps` REAL NOT NULL,
                                `minFps` INTEGER NOT NULL,
                                `maxFps` INTEGER NOT NULL,
                                `minTempCelsius` REAL,
                                `maxTempCelsius` REAL,
                                `startBatteryPercent` INTEGER,
                                `endBatteryPercent` INTEGER,
                                `primaryApp` TEXT NOT NULL,
                                `isInProgress` INTEGER NOT NULL DEFAULT 0
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `telemetry_samples` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `sessionId` INTEGER NOT NULL,
                                `timestampMillis` INTEGER NOT NULL,
                                `fps` INTEGER NOT NULL,
                                `batteryPercent` INTEGER,
                                `batteryTempCelsius` REAL,
                                `foregroundApp` TEXT NOT NULL,
                                FOREIGN KEY(`sessionId`) REFERENCES `recording_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_telemetry_samples_sessionId` ON `telemetry_samples` (`sessionId`)",
                        )
                        db.execSQL(
                            """
                            INSERT INTO recording_sessions (
                                id, startedAtMillis, endedAtMillis, sampleCount, avgFps, minFps, maxFps,
                                minTempCelsius, maxTempCelsius, startBatteryPercent, endBatteryPercent, primaryApp, isInProgress
                            ) VALUES (1, 1000, 2000, 2, 58.0, 56, 60, 34.0, 35.0, 90, 89, 'com.v3.app', 0)
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO telemetry_samples (
                                sessionId, timestampMillis, fps, batteryPercent, batteryTempCelsius, foregroundApp
                            ) VALUES (1, 1000, 56, 90, 34.0, 'com.v3.app'),
                                     (1, 2000, 60, 89, 35.0, 'com.v3.app')
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        openHelper.writableDatabase.close()
        openHelper.close()

        val migratedDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5)
            .build()

        try {
            val repo = DefaultSessionRepository(migratedDb.sessionDao())
            val legacySessions = repo.observeSessions().first()
            assertEquals(1, legacySessions.size)
            assertEquals("com.v3.app", legacySessions.single().primaryApp)
            assertEquals(null, legacySessions.single().avgPowerWatts)

            val newId = repo.saveSession(
                listOf(
                    TelemetrySample(
                        timestampMillis = 10_000L,
                        fps = 60,
                        batteryPercent = 85,
                        batteryTempCelsius = 36.0f,
                        foregroundApp = "com.v4.game",
                        frameTimeMs = 16.7f,
                        onePercentLowFps = 52,
                        powerWatts = 4.8f,
                    ),
                    TelemetrySample(
                        timestampMillis = 11_000L,
                        fps = 56,
                        batteryPercent = 85,
                        batteryTempCelsius = 36.5f,
                        foregroundApp = "com.v4.game",
                        frameTimeMs = 17.9f,
                        onePercentLowFps = 48,
                        powerWatts = 5.4f,
                    ),
                ),
            )!!

            val detail = repo.observeSessionDetail(newId).first()!!
            assertEquals(50, detail.summary.onePercentLowFps)
            assertEquals(5.1f, detail.summary.avgPowerWatts ?: 0f, 0.01f)
            assertEquals(5.4f, detail.summary.peakPowerWatts ?: 0f, 0.01f)
            assertEquals(16.7f, detail.samples.first().frameTimeMs ?: 0f, 0.01f)
            assertEquals(52, detail.samples.first().onePercentLowFps)
            assertEquals(4.8f, detail.samples.first().powerWatts ?: 0f, 0.01f)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun incrementalDaoLifecycle_hidesDraftsFinalizesAndRecoversCrashedDrafts() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

        try {
            val repo = DefaultSessionRepository(db.sessionDao())

            // Draft 1: flushed samples, then left unfinished (simulates process kill).
            val crashedDraftId = repo.startDraftSession(startedAtMillis = 1_000L)
            repo.appendSamples(
                crashedDraftId,
                listOf(
                    TelemetrySample(1_000L, 60, 85, 35.0f, "com.game.one"),
                    TelemetrySample(2_000L, 40, 84, 36.0f, "com.game.one"),
                ),
            )
            // Draft 2: empty draft left unfinished (should be deleted on recovery).
            repo.startDraftSession(startedAtMillis = 5_000L)

            // Neither draft should appear in HistoryScreen before recovery.
            assertTrue(repo.observeSessions().first().isEmpty())

            // Recover unfinished sessions on startup.
            val recoveredCount = repo.recoverUnfinishedSessions()
            assertEquals(1, recoveredCount)

            val sessions = repo.observeSessions().first()
            assertEquals(1, sessions.size)
            assertEquals(crashedDraftId, sessions.single().id)
            assertEquals(2, sessions.single().sampleCount)
            assertEquals(50.0f, sessions.single().avgFps, 0.01f)
            assertEquals(40, sessions.single().minFps)
            assertEquals(60, sessions.single().maxFps)
            assertEquals("com.game.one", sessions.single().primaryApp)
        } finally {
            db.close()
        }
    }
}
