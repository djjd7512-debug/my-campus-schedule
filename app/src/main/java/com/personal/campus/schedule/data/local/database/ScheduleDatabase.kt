package com.personal.campus.schedule.data.local.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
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
    version = 3,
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

        /**
         * Non-destructive migration from V1.2–V1.4.1 schema (v2) to V1.5.0 schema (v3):
         * adds per-semester official `semesterCode`, independent startDate/timeSlots customization
         * protection flags, and explicit `isCurrentForReminder` distinction while preserving
         * 100% of existing semesters, courses, sessions, overrides, timeSlots, and calendar mappings.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `semesters` ADD COLUMN `semesterCode` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `semesters` ADD COLUMN `userCustomizedStartDate` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `semesters` ADD COLUMN `userCustomizedTimeSlots` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `semesters` ADD COLUMN `isCurrentForReminder` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_semesters_semesterCode` ON `semesters` (`semesterCode`)")

                db.query("SELECT id, name, isActive FROM semesters ORDER BY id ASC").use { cursor ->
                    var hasActive = false
                    var firstId: Long? = null
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val name = cursor.getString(1).orEmpty()
                        val isActive = cursor.getInt(2) == 1
                        if (firstId == null) firstId = id
                        val normalizedCode = JwxtSyncStateMachine.normalizeSemesterKey(name).orEmpty()
                        db.execSQL(
                            "UPDATE `semesters` SET `semesterCode` = ? WHERE `id` = ?",
                            arrayOf<Any>(normalizedCode, id)
                        )
                        if (isActive) {
                            hasActive = true
                            db.execSQL(
                                "UPDATE `semesters` SET `isCurrentForReminder` = 1 WHERE `id` = ?",
                                arrayOf<Any>(id)
                            )
                        }
                    }
                    if (!hasActive && firstId != null) {
                        db.execSQL(
                            "UPDATE `semesters` SET `isActive` = 1, `isCurrentForReminder` = 1 WHERE `id` = ?",
                            arrayOf<Any>(firstId)
                        )
                    }
                }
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
