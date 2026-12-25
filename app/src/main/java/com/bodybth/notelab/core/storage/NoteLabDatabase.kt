package com.bodybth.notelab.core.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [DocumentEntity::class, PageMetaEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class NoteLabDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun pageMetaDao(): PageMetaDao

    companion object {
        private const val DB_NAME = "notelab_meta.db"

        fun create(context: Context): NoteLabDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                NoteLabDatabase::class.java,
                DB_NAME,
            ).build()
    }
}
