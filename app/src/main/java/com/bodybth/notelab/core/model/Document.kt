package com.bodybth.notelab.core.model

enum class DocumentMode(val code: Int) {
    INFINITE_CANVAS(0),
    NOTEBOOK(1),
    PDF(2);

    companion object {
        fun fromCode(code: Int): DocumentMode =
            entries.firstOrNull { it.code == code } ?: INFINITE_CANVAS
    }
}

enum class PageTemplateType(val code: Int, val displayName: String) {
    BLANK(0, "Blank"),
    LINED(1, "Lined"),
    GRID(2, "Grid"),
    CORNELL(3, "Cornell"),
    ISOMETRIC(4, "Isometric");

    companion object {
        fun fromCode(code: Int): PageTemplateType =
            entries.firstOrNull { it.code == code } ?: BLANK
    }
}

enum class PaperSize(
    val code: Int,
    val displayName: String,
    val widthPt: Float,
    val heightPt: Float,
) {
    A4_PORTRAIT(0, "A4 Portrait", 595f, 842f),
    A4_LANDSCAPE(1, "A4 Landscape", 842f, 595f),
    WIDE_16_9(2, "16:9 Wide", 960f, 540f),
    LETTER(3, "Letter", 612f, 792f);

    companion object {
        fun fromCode(code: Int): PaperSize =
            entries.firstOrNull { it.code == code } ?: A4_PORTRAIT
    }
}

enum class PaperTint(
    val code: Int,
    val displayName: String,
    val backgroundArgb: Int,
    val minorLineArgb: Int,
    val majorLineArgb: Int,
    val marginLineArgb: Int,
    val isDark: Boolean,
) {
    PURE_WHITE(
        code = 0,
        displayName = "Pure White",
        backgroundArgb = 0xFFFFFFFF.toInt(),
        minorLineArgb = 0xFFDCE4EE.toInt(),
        majorLineArgb = 0xFFB5C4D8.toInt(),
        marginLineArgb = 0xFFE5989B.toInt(),
        isDark = false,
    ),
    WARM_CREAM(
        code = 1,
        displayName = "Warm Cream",
        backgroundArgb = 0xFFFAF5E8.toInt(),
        minorLineArgb = 0xFFE4DBC6.toInt(),
        majorLineArgb = 0xFFCBC0A4.toInt(),
        marginLineArgb = 0xFFDF9A92.toInt(),
        isDark = false,
    ),
    SOFT_DARK(
        code = 2,
        displayName = "Soft Dark",
        backgroundArgb = 0xFF1C1F26.toInt(),
        minorLineArgb = 0xFF2D3340.toInt(),
        majorLineArgb = 0xFF424B5E.toInt(),
        marginLineArgb = 0xFF7D454B.toInt(),
        isDark = true,
    );

    companion object {
        fun fromCode(code: Int): PaperTint =
            entries.firstOrNull { it.code == code } ?: PURE_WHITE
    }
}

enum class TemplateSpacing(
    val code: Int,
    val displayName: String,
    val spacingPt: Float,
) {
    NARROW(0, "Narrow", 20f),
    MEDIUM(1, "Medium", 28f),
    WIDE(2, "Wide", 36f);

    companion object {
        fun fromCode(code: Int): TemplateSpacing =
            entries.firstOrNull { it.code == code } ?: MEDIUM
    }
}

enum class PdfImportMode(val code: Int) {
    INTERNAL_COPY(0),
    LINKED_URI(1);

    companion object {
        fun fromCode(code: Int): PdfImportMode =
            entries.firstOrNull { it.code == code } ?: INTERNAL_COPY
    }
}

enum class BrowsingMode(val code: Int) {
    VERTICAL_CONTINUOUS(0),
    HORIZONTAL_SINGLE(1),
    TWO_PAGE_SPREAD(2);

    companion object {
        fun fromCode(code: Int): BrowsingMode =
            entries.firstOrNull { it.code == code } ?: VERTICAL_CONTINUOUS
    }
}

data class Document(
    val id: String,
    val title: String,
    val mode: DocumentMode = DocumentMode.INFINITE_CANVAS,
    val folderId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val lastPageIndex: Int = 0,
    val lastViewportX: Float = 0f,
    val lastViewportY: Float = 0f,
    val lastZoom: Float = 1f,
    val pdfSourceUri: String? = null,
    val pdfImportMode: PdfImportMode = PdfImportMode.INTERNAL_COPY,
    val pageCount: Int = 1,
    val browsingMode: BrowsingMode = BrowsingMode.VERTICAL_CONTINUOUS,
    val smartDarkMode: Boolean = false,
    val isFavorite: Boolean = false,
    val isLocked: Boolean = false,
    val defaultTemplateType: PageTemplateType = PageTemplateType.BLANK,
    val defaultPaperTint: PaperTint = PaperTint.PURE_WHITE,
    val defaultTemplateSpacing: TemplateSpacing = TemplateSpacing.MEDIUM,
    val defaultPageWidth: Float = PaperSize.A4_PORTRAIT.widthPt,
    val defaultPageHeight: Float = PaperSize.A4_PORTRAIT.heightPt,
)
