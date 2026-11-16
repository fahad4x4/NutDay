package com.abufaisal.nutday.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ProjectEntity::class, ExportEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class NutDayDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun exportDao(): ExportDao

    companion object {
        /** v2 adds the camera-motion path used to glue overlays to the scene. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE projects ADD COLUMN cameraPathBlob BLOB")
            }
        }
    }
}
