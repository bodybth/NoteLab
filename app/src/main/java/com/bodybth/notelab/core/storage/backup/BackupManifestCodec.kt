package com.bodybth.notelab.core.storage.backup

import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.DocumentTagRef
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.PageMargins
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperSize
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.model.TemplateSpacing
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.VirtualPage
import java.io.IOException

/**
 * Pure-Kotlin JSON serializer/parser for [BackupManifest] (zero external JSON libraries,
 * zero dependence on Android stubbed `org.json` so JVM unit tests run 100% identically to device).
 */
object BackupManifestCodec {

    fun encode(manifest: BackupManifest): String {
        val sb = StringBuilder(4096)
        val w = JsonWriter(sb)
        w.obj {
            w.field("schemaVersion", manifest.schemaVersion)
            w.field("createdAt", manifest.createdAt)
            w.field("includesCopiedPdfs", manifest.includesCopiedPdfs)

            w.fieldArray("folders") {
                for (f in manifest.folders) {
                    w.arrayElemObj {
                        w.field("id", f.id)
                        w.field("name", f.name)
                        w.fieldNullable("parentFolderId", f.parentFolderId)
                        w.field("colorArgb", f.colorArgb)
                        w.field("createdAt", f.createdAt)
                        w.field("updatedAt", f.updatedAt)
                    }
                }
            }

            w.fieldArray("tags") {
                for (t in manifest.tags) {
                    w.arrayElemObj {
                        w.field("id", t.id)
                        w.field("name", t.name)
                        w.field("colorArgb", t.colorArgb)
                    }
                }
            }

            w.fieldArray("documents") {
                for (d in manifest.documents) {
                    w.arrayElemObj {
                        w.field("id", d.id)
                        w.field("title", d.title)
                        w.field("mode", d.mode.code)
                        w.fieldNullable("folderId", d.folderId)
                        w.field("createdAt", d.createdAt)
                        w.field("updatedAt", d.updatedAt)
                        w.field("lastPageIndex", d.lastPageIndex)
                        w.field("lastViewportX", d.lastViewportX.toDouble())
                        w.field("lastViewportY", d.lastViewportY.toDouble())
                        w.field("lastZoom", d.lastZoom.toDouble())
                        w.fieldNullable("pdfSourceUri", d.pdfSourceUri)
                        w.field("pdfImportMode", d.pdfImportMode.code)
                        w.field("pageCount", d.pageCount)
                        w.field("browsingMode", d.browsingMode.code)
                        w.field("smartDarkMode", d.smartDarkMode)
                        w.field("isFavorite", d.isFavorite)
                        w.field("isLocked", d.isLocked)
                        w.field("defaultTemplateType", d.defaultTemplateType.code)
                        w.field("defaultPaperTint", d.defaultPaperTint.code)
                        w.field("defaultTemplateSpacing", d.defaultTemplateSpacing.code)
                        w.field("defaultPageWidth", d.defaultPageWidth.toDouble())
                        w.field("defaultPageHeight", d.defaultPageHeight.toDouble())
                    }
                }
            }

            w.fieldArray("documentTagRefs") {
                for (ref in manifest.documentTagRefs) {
                    w.arrayElemObj {
                        w.field("documentId", ref.documentId)
                        w.field("tagId", ref.tagId)
                    }
                }
            }

            w.fieldArray("pages") {
                for (p in manifest.pages) {
                    w.arrayElemObj {
                        w.field("id", p.id)
                        w.field("documentId", p.documentId)
                        w.field("orderIndex", p.orderIndex)
                        w.field("width", p.width.toDouble())
                        w.field("height", p.height.toDouble())
                        w.field("isInfinite", p.isInfinite)
                        w.field("originX", p.originX.toDouble())
                        w.field("originY", p.originY.toDouble())
                        w.field("marginLeft", p.margins.left.toDouble())
                        w.field("marginTop", p.margins.top.toDouble())
                        w.field("marginRight", p.margins.right.toDouble())
                        w.field("marginBottom", p.margins.bottom.toDouble())
                        w.field("rotation", p.rotation)
                        w.field("templateType", p.templateType.code)
                        w.field("paperTint", p.paperTint.code)
                        w.field("templateSpacing", p.templateSpacing.code)
                        w.fieldNullableInt("pdfSourcePageIndex", p.pdfSourcePageIndex)
                        w.fieldNullable("pdfSourcePath", p.pdfSourcePath)
                        w.field("isBookmarked", p.isBookmarked)
                        w.field("isDeleted", p.isDeleted)
                        w.fieldNullableLong("deletedAt", p.deletedAt)
                    }
                }
            }

            w.fieldArray("penPresets") {
                for (pr in manifest.penPresets) {
                    w.arrayElemObj {
                        w.field("id", pr.id)
                        w.field("name", pr.name)
                        w.field("toolType", pr.toolType.id.toInt())
                        w.field("colorArgb", pr.colorArgb)
                        w.field("widthPx", pr.widthPx.toDouble())
                        w.field("opacity", pr.opacity.toDouble())
                        w.field("softness", pr.softness.toDouble())
                        w.field("adaptiveWidth", pr.adaptiveWidth)
                        w.field("orderIndex", pr.orderIndex)
                    }
                }
            }

            val s = manifest.settings
            if (s != null) {
                w.fieldObj("settings") {
                    w.field("freeMovementOfPaper", s.freeMovementOfPaper)
                    w.field("darkCanvasBackground", s.darkCanvasBackground)
                    w.field("slideToAddNewPage", s.slideToAddNewPage)
                    w.field("autoAddPageAtBottom", s.autoAddPageAtBottom)
                    w.field("quickNotePaperSizeCode", s.quickNotePaperSizeCode)
                    w.field("quickNoteTemplateCode", s.quickNoteTemplateCode)
                    w.field("quickNotePaperTintCode", s.quickNotePaperTintCode)
                    w.field("quickNoteSpacingCode", s.quickNoteSpacingCode)
                    w.fieldIntArray("recentColors", s.recentColors)
                    w.fieldIntArray("favoriteColors", s.favoriteColors)
                }
            }

            w.fieldObj("bundledPdfFiles") {
                for ((k, v) in manifest.bundledPdfFiles) {
                    w.field(k, v)
                }
            }
        }
        return sb.toString()
    }

    @Throws(IOException::class)
    fun decode(json: String): BackupManifest {
        val root = JsonParser(json).parseObject()
        val schemaVersion = root.reqInt("schemaVersion")
        if (schemaVersion <= 0 || schemaVersion > BackupManifest.CURRENT_SCHEMA_VERSION) {
            throw IOException("Unsupported backup schemaVersion: $schemaVersion")
        }
        val createdAt = root.optLong("createdAt", 0L)
        val includesCopiedPdfs = root.optBool("includesCopiedPdfs", false)

        val folders = root.optList("folders").map { raw ->
            val o = raw.asObject()
            Folder(
                id = o.reqString("id"),
                name = o.reqString("name"),
                parentFolderId = o.optString("parentFolderId"),
                colorArgb = o.optInt("colorArgb", 0xFF3B82F6.toInt()),
                createdAt = o.optLong("createdAt", 0L),
                updatedAt = o.optLong("updatedAt", 0L),
            )
        }

        val tags = root.optList("tags").map { raw ->
            val o = raw.asObject()
            Tag(
                id = o.reqString("id"),
                name = o.reqString("name"),
                colorArgb = o.optInt("colorArgb", 0xFF10B981.toInt()),
            )
        }

        val documents = root.optList("documents").map { raw ->
            val o = raw.asObject()
            Document(
                id = o.reqString("id"),
                title = o.reqString("title"),
                mode = DocumentMode.fromCode(o.optInt("mode", 0)),
                folderId = o.optString("folderId"),
                createdAt = o.optLong("createdAt", 0L),
                updatedAt = o.optLong("updatedAt", 0L),
                lastPageIndex = o.optInt("lastPageIndex", 0),
                lastViewportX = o.optFloat("lastViewportX", 0f),
                lastViewportY = o.optFloat("lastViewportY", 0f),
                lastZoom = o.optFloat("lastZoom", 1f),
                pdfSourceUri = o.optString("pdfSourceUri"),
                pdfImportMode = PdfImportMode.fromCode(o.optInt("pdfImportMode", 0)),
                pageCount = o.optInt("pageCount", 1),
                browsingMode = BrowsingMode.fromCode(o.optInt("browsingMode", 0)),
                smartDarkMode = o.optBool("smartDarkMode", false),
                isFavorite = o.optBool("isFavorite", false),
                isLocked = o.optBool("isLocked", false),
                defaultTemplateType = PageTemplateType.fromCode(o.optInt("defaultTemplateType", 0)),
                defaultPaperTint = PaperTint.fromCode(o.optInt("defaultPaperTint", 0)),
                defaultTemplateSpacing = TemplateSpacing.fromCode(o.optInt("defaultTemplateSpacing", 1)),
                defaultPageWidth = o.optFloat("defaultPageWidth", PaperSize.A4_PORTRAIT.widthPt),
                defaultPageHeight = o.optFloat("defaultPageHeight", PaperSize.A4_PORTRAIT.heightPt),
            )
        }

        val refs = root.optList("documentTagRefs").map { raw ->
            val o = raw.asObject()
            DocumentTagRef(
                documentId = o.reqString("documentId"),
                tagId = o.reqString("tagId"),
            )
        }

        val pages = root.optList("pages").map { raw ->
            val o = raw.asObject()
            VirtualPage(
                id = o.reqString("id"),
                documentId = o.reqString("documentId"),
                orderIndex = o.optInt("orderIndex", 0),
                width = o.optFloat("width", 0f),
                height = o.optFloat("height", 0f),
                isInfinite = o.optBool("isInfinite", true),
                originX = o.optFloat("originX", 0f),
                originY = o.optFloat("originY", 0f),
                margins = PageMargins(
                    left = o.optFloat("marginLeft", 0f),
                    top = o.optFloat("marginTop", 0f),
                    right = o.optFloat("marginRight", 0f),
                    bottom = o.optFloat("marginBottom", 0f),
                ),
                rotation = o.optInt("rotation", 0),
                templateType = PageTemplateType.fromCode(o.optInt("templateType", 0)),
                paperTint = PaperTint.fromCode(o.optInt("paperTint", 0)),
                templateSpacing = TemplateSpacing.fromCode(o.optInt("templateSpacing", 1)),
                pdfSourcePageIndex = o.optNullableInt("pdfSourcePageIndex"),
                pdfSourcePath = o.optString("pdfSourcePath"),
                isBookmarked = o.optBool("isBookmarked", false),
                isDeleted = o.optBool("isDeleted", false),
                deletedAt = o.optNullableLong("deletedAt"),
            )
        }

        val presets = root.optList("penPresets").mapIndexed { idx, raw ->
            val o = raw.asObject()
            PenPreset(
                id = o.reqString("id"),
                name = o.reqString("name"),
                toolType = ToolType.fromId(o.optInt("toolType", 1).toByte()),
                colorArgb = o.optInt("colorArgb", 0xFF1A1C1E.toInt()),
                widthPx = o.optFloat("widthPx", 3.5f),
                opacity = o.optFloat("opacity", 1f),
                softness = o.optFloat("softness", 0.55f),
                adaptiveWidth = o.optBool("adaptiveWidth", false),
                orderIndex = o.optInt("orderIndex", idx),
            )
        }

        val settings = root.optObject("settings")?.let { s ->
            BackupSettingsPayload(
                freeMovementOfPaper = s.optBool("freeMovementOfPaper", false),
                darkCanvasBackground = s.optBool("darkCanvasBackground", false),
                slideToAddNewPage = s.optBool("slideToAddNewPage", true),
                autoAddPageAtBottom = s.optBool("autoAddPageAtBottom", true),
                quickNotePaperSizeCode = s.optInt("quickNotePaperSizeCode", 0),
                quickNoteTemplateCode = s.optInt("quickNoteTemplateCode", 1),
                quickNotePaperTintCode = s.optInt("quickNotePaperTintCode", 1),
                quickNoteSpacingCode = s.optInt("quickNoteSpacingCode", 1),
                recentColors = s.optList("recentColors").mapNotNull { (it as? Number)?.toInt() },
                favoriteColors = s.optList("favoriteColors").mapNotNull { (it as? Number)?.toInt() },
            )
        }

        val bundledPdfFiles = LinkedHashMap<String, String>()
        root.optObject("bundledPdfFiles")?.forEach { (k, v) ->
            if (v is String) bundledPdfFiles[k] = v
        }

        return BackupManifest(
            schemaVersion = schemaVersion,
            createdAt = createdAt,
            includesCopiedPdfs = includesCopiedPdfs,
            folders = folders,
            tags = tags,
            documents = documents,
            documentTagRefs = refs,
            pages = pages,
            penPresets = presets,
            settings = settings,
            bundledPdfFiles = bundledPdfFiles,
        )
    }

    // ---- Compact pure-Kotlin JSON writer ----

    private class JsonWriter(private val sb: StringBuilder) {
        private val needCommaStack = ArrayDeque<Boolean>()

        fun obj(block: () -> Unit) {
            sb.append('{')
            needCommaStack.addLast(false)
            block()
            needCommaStack.removeLast()
            sb.append('}')
        }

        fun arrayElemObj(block: () -> Unit) {
            commaIfNeeded()
            obj(block)
        }

        fun fieldObj(name: String, block: () -> Unit) {
            writeKey(name)
            obj(block)
        }

        fun fieldArray(name: String, block: () -> Unit) {
            writeKey(name)
            sb.append('[')
            needCommaStack.addLast(false)
            block()
            needCommaStack.removeLast()
            sb.append(']')
        }

        fun fieldIntArray(name: String, values: List<Int>) {
            fieldArray(name) {
                for (v in values) {
                    commaIfNeeded()
                    sb.append(v)
                }
            }
        }

        fun field(name: String, value: String) {
            writeKey(name)
            writeString(value)
        }

        fun fieldNullable(name: String, value: String?) {
            writeKey(name)
            if (value == null) sb.append("null") else writeString(value)
        }

        fun field(name: String, value: Int) {
            writeKey(name)
            sb.append(value)
        }

        fun fieldNullableInt(name: String, value: Int?) {
            writeKey(name)
            if (value == null) sb.append("null") else sb.append(value)
        }

        fun field(name: String, value: Long) {
            writeKey(name)
            sb.append(value)
        }

        fun fieldNullableLong(name: String, value: Long?) {
            writeKey(name)
            if (value == null) sb.append("null") else sb.append(value)
        }

        fun field(name: String, value: Double) {
            writeKey(name)
            sb.append(if (value.isFinite()) value else 0.0)
        }

        fun field(name: String, value: Boolean) {
            writeKey(name)
            sb.append(if (value) "true" else "false")
        }

        private fun writeKey(name: String) {
            commaIfNeeded()
            writeString(name)
            sb.append(':')
        }

        private fun commaIfNeeded() {
            if (needCommaStack.isEmpty()) return
            if (needCommaStack.last()) {
                sb.append(',')
            } else {
                needCommaStack.removeLast()
                needCommaStack.addLast(true)
            }
        }

        private fun writeString(s: String) {
            sb.append('"')
            for (ch in s) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\b' -> sb.append("\\b")
                    '\u000C' -> sb.append("\\f")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> {
                        if (ch.code < 0x20) {
                            sb.append("\\u")
                            sb.append(ch.code.toString(16).padStart(4, '0'))
                        } else {
                            sb.append(ch)
                        }
                    }
                }
            }
            sb.append('"')
        }
    }

    // ---- Compact pure-Kotlin recursive-descent JSON parser ----

    private class JsonParser(private val s: String) {
        private var pos = 0

        @Suppress("UNCHECKED_CAST")
        fun parseObject(): Map<String, Any?> {
            skipWs()
            val v = parseValue()
            return v as? Map<String, Any?> ?: throw IOException("Expected JSON object at root")
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) throw IOException("Unexpected end of JSON")
            return when (val ch = s[pos]) {
                '{' -> parseObj()
                '[' -> parseArr()
                '"' -> parseStr()
                't' -> {
                    expectLiteral("true")
                    true
                }
                'f' -> {
                    expectLiteral("false")
                    false
                }
                'n' -> {
                    expectLiteral("null")
                    null
                }
                '-', in '0'..'9' -> parseNum()
                else -> throw IOException("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObj(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = parseStr()
                skipWs()
                expectChar(':')
                val value = parseValue()
                map[key] = value
                skipWs()
                when {
                    peek(',') -> pos++
                    peek('}') -> {
                        pos++
                        return map
                    }
                    else -> throw IOException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArr(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWs()
                when {
                    peek(',') -> pos++
                    peek(']') -> {
                        pos++
                        return list
                    }
                    else -> throw IOException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseStr(): String {
            expectChar('"')
            val out = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos++]
                when (ch) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (pos >= s.length) throw IOException("Unterminated escape")
                        when (val esc = s[pos++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw IOException("Invalid unicode escape")
                                val hex = s.substring(pos, pos + 4)
                                pos += 4
                                out.append(hex.toInt(16).toChar())
                            }
                            else -> throw IOException("Unknown escape \\$esc")
                        }
                    }
                    else -> out.append(ch)
                }
            }
            throw IOException("Unterminated string")
        }

        private fun parseNum(): Number {
            val start = pos
            if (peek('-')) pos++
            while (pos < s.length && s[pos] in '0'..'9') pos++
            var isFloat = false
            if (peek('.')) {
                isFloat = true
                pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (peek('e') || peek('E')) {
                isFloat = true
                pos++
                if (peek('+') || peek('-')) pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val token = s.substring(start, pos)
            return if (isFloat) {
                token.toDoubleOrNull() ?: throw IOException("Invalid number: $token")
            } else {
                token.toLongOrNull() ?: token.toDoubleOrNull() ?: throw IOException("Invalid number: $token")
            }
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun peek(ch: Char): Boolean = pos < s.length && s[pos] == ch

        private fun expectChar(ch: Char) {
            if (pos >= s.length || s[pos] != ch) throw IOException("Expected '$ch' at $pos")
            pos++
        }

        private fun expectLiteral(lit: String) {
            if (!s.startsWith(lit, pos)) throw IOException("Expected '$lit' at $pos")
            pos += lit.length
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun Any?.asObject(): Map<String, Any?> =
        this as? Map<String, Any?> ?: throw IOException("Expected JSON object element")

    private fun Map<String, Any?>.reqString(key: String): String =
        this[key] as? String ?: throw IOException("Missing required string field '$key'")

    private fun Map<String, Any?>.optString(key: String): String? = this[key] as? String

    private fun Map<String, Any?>.reqInt(key: String): Int =
        (this[key] as? Number)?.toInt() ?: throw IOException("Missing required integer field '$key'")

    private fun Map<String, Any?>.optInt(key: String, default: Int): Int =
        (this[key] as? Number)?.toInt() ?: default

    private fun Map<String, Any?>.optNullableInt(key: String): Int? =
        (this[key] as? Number)?.toInt()

    private fun Map<String, Any?>.optLong(key: String, default: Long): Long =
        (this[key] as? Number)?.toLong() ?: default

    private fun Map<String, Any?>.optNullableLong(key: String): Long? =
        (this[key] as? Number)?.toLong()

    private fun Map<String, Any?>.optFloat(key: String, default: Float): Float =
        (this[key] as? Number)?.toFloat() ?: default

    private fun Map<String, Any?>.optBool(key: String, default: Boolean): Boolean =
        this[key] as? Boolean ?: default

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.optList(key: String): List<Any?> =
        this[key] as? List<Any?> ?: emptyList()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.optObject(key: String): Map<String, Any?>? =
        this[key] as? Map<String, Any?>
}
