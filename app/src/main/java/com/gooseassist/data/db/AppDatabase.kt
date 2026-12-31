package com.gooseassist.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [GameEntity::class, PlayerEntity::class, EventEntity::class, ReplaySource::class],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun gameDao(): GameDao
    abstract fun playerDao(): PlayerDao
    abstract fun eventDao(): EventDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "smart-review.db",
            ).addMigrations(
                EventSchemaMigration.MIGRATION_1_2,
                EventSchemaMigration.MIGRATION_2_3,
                EventSchemaMigration.MIGRATION_3_4,
            ).build().also { instance = it }
        }
    }
}
