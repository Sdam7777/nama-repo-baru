package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        MangaEntity::class,
        ChapterEntity::class,
        ReadingHistoryEntity::class,
        DownloadTaskEntity::class,
        LocalComicEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class ShinigamiDatabase : RoomDatabase() {
    abstract fun mangaDao(): MangaDao
    abstract fun chapterDao(): ChapterDao
    abstract fun historyDao(): HistoryDao
    abstract fun downloadTaskDao(): DownloadTaskDao
    abstract fun localComicDao(): LocalComicDao

    companion object {
        fun create(context: Context): ShinigamiDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                ShinigamiDatabase::class.java,
                "shinigami_reader.db"
            )
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
