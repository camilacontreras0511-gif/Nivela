package com.nivela.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [GlucoseReadingEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class NivelaDatabase : RoomDatabase() {

    abstract fun glucoseReadingDao(): GlucoseReadingDao

    companion object {
        private const val DATABASE_NAME = "nivela.db"

        @Volatile
        private var instance: NivelaDatabase? = null

        fun getInstance(context: Context): NivelaDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NivelaDatabase::class.java,
                    DATABASE_NAME,
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
    }
}
