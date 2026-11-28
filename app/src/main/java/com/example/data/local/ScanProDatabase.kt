package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [DocumentEntity::class, FolderEntity::class],
    version = 1,
    exportSchema = false
)
abstract class ScanProDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun folderDao(): FolderDao

    companion object {
        @Volatile
        private var INSTANCE: ScanProDatabase? = null

        fun getInstance(context: Context): ScanProDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ScanProDatabase::class.java,
                    "scanpro_database.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
