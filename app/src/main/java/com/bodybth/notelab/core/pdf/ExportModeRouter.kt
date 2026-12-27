package com.bodybth.notelab.core.pdf

/**
 * Export modes supported by [com.bodybth.notelab.feature.editor.ExportDialog].
 */
enum class ExportModeOption {
    FULL_PDF,
    RANGE_PDF,
    CURRENT_IMAGE,
}

/**
 * Snapshot of all user-selected export options used to detect stale cached [ExportResult]s.
 */
data class ExportRequestSpec(
    val mode: ExportModeOption,
    val rangeInput: String,
    val includeAnnotations: Boolean,
    val imageFormat: ImageExportFormat,
    val imageScale: Float,
)

enum class ExportLauncherKind {
    PDF,
    PNG,
    JPEG,
}

data class ExportOutputDescriptor(
    val mimeType: String,
    val extension: String,
    val launcherKind: ExportLauncherKind,
    val isPdf: Boolean,
)

/**
 * Pure-Kotlin router guaranteeing that Full PDF / Pages PDF exports ALWAYS route to
 * `application/pdf` (`.pdf`), and Current Page Image exports ALWAYS route to `image/png`
 * or `image/jpeg`, with strict stale-result validation.
 */
object ExportModeRouter {

    const val MIME_PDF: String = "application/pdf"

    fun resolveOutput(
        mode: ExportModeOption,
        imageFormat: ImageExportFormat = ImageExportFormat.PNG,
    ): ExportOutputDescriptor = when (mode) {
        ExportModeOption.FULL_PDF,
        ExportModeOption.RANGE_PDF,
        -> ExportOutputDescriptor(
            mimeType = MIME_PDF,
            extension = "pdf",
            launcherKind = ExportLauncherKind.PDF,
            isPdf = true,
        )

        ExportModeOption.CURRENT_IMAGE -> when (imageFormat) {
            ImageExportFormat.PNG -> ExportOutputDescriptor(
                mimeType = ImageExportFormat.PNG.mimeType,
                extension = ImageExportFormat.PNG.extension,
                launcherKind = ExportLauncherKind.PNG,
                isPdf = false,
            )

            ImageExportFormat.JPG -> ExportOutputDescriptor(
                mimeType = ImageExportFormat.JPG.mimeType,
                extension = ImageExportFormat.JPG.extension,
                launcherKind = ExportLauncherKind.JPEG,
                isPdf = false,
            )
        }
    }

    fun resolveMimeType(result: ExportResult): String {
        val normalized = result.mimeType.trim().lowercase()
        return when {
            normalized == MIME_PDF || result.suggestedFileName.lowercase().endsWith(".pdf") -> MIME_PDF
            normalized == ImageExportFormat.PNG.mimeType || result.suggestedFileName.lowercase().endsWith(".png") ->
                ImageExportFormat.PNG.mimeType
            else -> ImageExportFormat.JPG.mimeType
        }
    }

    fun resolveLauncherKind(result: ExportResult): ExportLauncherKind = when (resolveMimeType(result)) {
        MIME_PDF -> ExportLauncherKind.PDF
        ImageExportFormat.PNG.mimeType -> ExportLauncherKind.PNG
        else -> ExportLauncherKind.JPEG
    }

    /**
     * Returns true ONLY if [result] matches the exact output type expected by [mode] and [imageFormat].
     * Prevents a previously generated PNG/JPG from being saved or shared after switching to Full PDF.
     */
    fun resultMatchesMode(
        result: ExportResult?,
        mode: ExportModeOption,
        imageFormat: ImageExportFormat,
    ): Boolean {
        if (result == null) return false
        val expected = resolveOutput(mode, imageFormat)
        val actualMime = resolveMimeType(result)
        val actualExtMatches = result.suggestedFileName.lowercase().endsWith(".${expected.extension}")
        return actualMime == expected.mimeType && actualExtMatches
    }

    fun defaultInitialMode(
        totalPages: Int,
        initialPageRange: String?,
    ): ExportModeOption = when {
        !initialPageRange.isNullOrBlank() && totalPages > 1 -> ExportModeOption.RANGE_PDF
        else -> ExportModeOption.FULL_PDF
    }
}
