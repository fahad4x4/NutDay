package com.abufaisal.nutday.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [ProjectEntity::class, ExportEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class NutDayDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun exportDao(): ExportDao
}
