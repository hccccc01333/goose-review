package com.gooseassist.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Additive migration only. Existing primary IDs and raw evidence are never rewritten. */
object EventSchemaMigration {
    val statements: List<String> = listOf(
        "ALTER TABLE events ADD COLUMN sourceEventId TEXT",
        "CREATE UNIQUE INDEX IF NOT EXISTS index_events_gameId_sourceEventId ON events (gameId, sourceEventId)",
        "CREATE INDEX IF NOT EXISTS index_events_gameId_roundIndex_offsetMs ON events (gameId, roundIndex, offsetMs)",
    )

    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(database: SupportSQLiteDatabase) {
            statements.forEach { database.execSQL(it) }
        }
    }

    /** v3：单人训练与真实对局分开。旧记录先按真实对局保留，再由证据回填/手动修正。 */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(database: SupportSQLiteDatabase) {
            database.execSQL("ALTER TABLE games ADD COLUMN training INTEGER NOT NULL DEFAULT 0")
        }
    }

    /** v4：把自动化/调试样本从真实对局中分出去；历史值由一次性回填判定。 */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(database: SupportSQLiteDatabase) {
            database.execSQL("ALTER TABLE games ADD COLUMN sample INTEGER NOT NULL DEFAULT 0")
        }
    }
}
