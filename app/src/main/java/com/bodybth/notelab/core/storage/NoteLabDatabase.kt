package com.bodybth.notelab.core.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DocumentEntity::class, PageMetaEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class NoteLabDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun pageMetaDao(): PageMetaDao

    companion object {
        private const val DB_NAME = "notelab_meta.db"

        /**
         * Preserves all Phase 1 documents & pages seamlessly when upgrading to Phase 2.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE documents ADD COLUMN pdfSourceUri TEXT")
                db.execSQL("ALTER TABLE documents ADD COLUMN pdfImportMode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE documents ADD COLUMN pageCount INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE documents ADD COLUMN browsingMode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE documents ADD COLUMN smartDarkMode INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE pages_meta ADD COLUMN pdfSourcePath TEXT")
                db.execSQL("ALTER TABLE pages_meta ADD COLUMN isBookmarked INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun create(context: Context): NoteLabDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                NoteLabDatabase::class.java,
                DB_NAME,
            )
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
