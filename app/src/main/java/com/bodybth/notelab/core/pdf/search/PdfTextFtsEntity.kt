package com.bodybth.notelab.core.pdf.search

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Room FTS4 virtual table caching extracted PDF text page-by-page ONLY after the user explicitly
 * opens Search inside a PDF (zero overhead on PDF import or normal viewing).
 */
@Fts4
@Entity(tableName = "pdf_text_fts")
data class PdfTextPageFtsEntity(
    val documentId: String,
    val sourcePdfKey: String,
    val pdfPageIndex: Int,
    val content: String,
)

@Entity(tableName = "pdf_search_index_meta")
data class PdfSearchIndexMetaEntity(
    @PrimaryKey val sourcePdfKey: String,
    val documentId: String,
    val totalPdfPages: Int,
    val indexedAt: Long,
)

data class PdfTextFtsRow(
    val pdfPageIndex: Int,
    val content: String,
)

@Dao
interface PdfSearchDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPages(pages: List<PdfTextPageFtsEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeta(meta: PdfSearchIndexMetaEntity)

    @Query("SELECT * FROM pdf_search_index_meta WHERE sourcePdfKey = :sourcePdfKey LIMIT 1")
    suspend fun getMeta(sourcePdfKey: String): PdfSearchIndexMetaEntity?

    @Query(
        """
        SELECT pdfPageIndex, content
        FROM pdf_text_fts
        WHERE sourcePdfKey = :sourcePdfKey AND content MATCH :ftsQuery
        ORDER BY pdfPageIndex ASC
        """,
    )
    suspend fun searchBySourceKey(sourcePdfKey: String, ftsQuery: String): List<PdfTextFtsRow>

    @Query("DELETE FROM pdf_text_fts WHERE sourcePdfKey = :sourcePdfKey")
    suspend fun deleteFtsBySourceKey(sourcePdfKey: String)

    @Query("DELETE FROM pdf_search_index_meta WHERE sourcePdfKey = :sourcePdfKey")
    suspend fun deleteMetaBySourceKey(sourcePdfKey: String)
}
