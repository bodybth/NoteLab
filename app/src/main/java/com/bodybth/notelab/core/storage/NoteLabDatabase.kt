package com.bodybth.notelab.core.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

import com.bodybth.notelab.core.pdf.search.PdfSearchDao
import com.bodybth.notelab.core.pdf.search.PdfSearchIndexMetaEntity
import com.bodybth.notelab.core.pdf.search.PdfTextPageFtsEntity

@Database(
    entities = [
        DocumentEntity::class,
        PageMetaEntity::class,
        FolderEntity::class,
        TagEntity::class,
        DocumentTagCrossRef::class,
        PdfTextPageFtsEntity::class,
        PdfSearchIndexMetaEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class NoteLabDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun pageMetaDao(): PageMetaDao
    abstract fun folderDao(): FolderDao
    abstract fun tagDao(): TagDao
    abstract fun pdfSearchDao(): PdfSearchDao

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

        /**
         * Preserves all Phase 1-2 documents & pages when upgrading to Phase 3
         * (Folders, Tags, Favorites, Notebook vector templates, Deleted Pages timestamps).
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE documents ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE documents ADD COLUMN defaultTemplateType INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE documents ADD COLUMN defaultPaperTint INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE documents ADD COLUMN defaultTemplateSpacing INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE documents ADD COLUMN defaultPageWidth REAL NOT NULL DEFAULT 595.0")
                db.execSQL("ALTER TABLE documents ADD COLUMN defaultPageHeight REAL NOT NULL DEFAULT 842.0")

                db.execSQL("ALTER TABLE pages_meta ADD COLUMN paperTint INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE pages_meta ADD COLUMN templateSpacing INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE pages_meta ADD COLUMN deletedAt INTEGER")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `folders` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `parentFolderId` TEXT,
                        `colorArgb` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_folders_parentFolderId` ON `folders` (`parentFolderId`)",
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tags` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `colorArgb` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `document_tag_cross_ref` (
                        `documentId` TEXT NOT NULL,
                        `tagId` TEXT NOT NULL,
                        PRIMARY KEY(`documentId`, `tagId`),
                        FOREIGN KEY(`documentId`) REFERENCES `documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_document_tag_cross_ref_tagId` ON `document_tag_cross_ref` (`tagId`)",
                )
            }
        }

        /**
         * Preserves all Phase 1-4 data when upgrading to Phase 5 (On-Demand PDF FTS4 Search cache).
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS `pdf_text_fts` USING FTS4(
                        `documentId` TEXT NOT NULL,
                        `sourcePdfKey` TEXT NOT NULL,
                        `pdfPageIndex` INTEGER NOT NULL,
                        `content` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pdf_search_index_meta` (
                        `sourcePdfKey` TEXT NOT NULL,
                        `documentId` TEXT NOT NULL,
                        `totalPdfPages` INTEGER NOT NULL,
                        `indexedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`sourcePdfKey`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * Preserves all Phase 1-5 data when upgrading to Phase 6 (Document Lock).
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE documents ADD COLUMN isLocked INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun create(context: Context): NoteLabDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                NoteLabDatabase::class.java,
                DB_NAME,
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
    }
}
