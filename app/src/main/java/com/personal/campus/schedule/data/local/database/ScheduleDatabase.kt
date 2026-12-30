package com.personal.campus.schedule.data.local.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.personal.campus.schedule.data.local.dao.ScheduleDao
import com.personal.campus.schedule.data.local.entity.CalendarEventMappingEntity
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity

@Database(
    entities = [
        SemesterEntity::class,
        CourseEntity::class,
        CourseSessionEntity::class,
        TimeSlotEntity::class,
        CourseOverrideEntity::class,
        CalendarEventMappingEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class ScheduleDatabase : RoomDatabase() {

    abstract fun scheduleDao(): ScheduleDao

    companion object {
        private const val DB_NAME = "my_campus_schedule.db"

        /**
         * Non-destructive migration from V1.0/V1.1 schema (v1) to V1.2 schema (v2),
         * adding `calendar_event_mappings` while preserving all existing user courses & edits.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `calendar_event_mappings` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `semesterId` INTEGER NOT NULL,
                        `sessionId` INTEGER NOT NULL,
                        `weekNumber` INTEGER NOT NULL,
                        `calendarId` INTEGER NOT NULL,
                        `systemEventId` INTEGER NOT NULL,
                        `fingerprint` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS `index_calendar_event_mappings_sessionId_weekNumber`
                    ON `calendar_event_mappings` (`sessionId`, `weekNumber`)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_calendar_event_mappings_semesterId`
                    ON `calendar_event_mappings` (`semesterId`)
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: ScheduleDatabase? = null

        fun getInstance(context: Context): ScheduleDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ScheduleDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
