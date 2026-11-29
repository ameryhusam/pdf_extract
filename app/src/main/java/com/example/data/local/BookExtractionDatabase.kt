package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [BookExtractionJobEntity::class, ExtractedPageEntity::class],
    version = 1,
    exportSchema = false
)
abstract class BookExtractionDatabase : RoomDatabase() {
    abstract fun bookExtractionDao(): BookExtractionDao

    companion object {
        @Volatile
        private var INSTANCE: BookExtractionDatabase? = null

        fun getInstance(context: Context): BookExtractionDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BookExtractionDatabase::class.java,
                    "book_extraction_db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
