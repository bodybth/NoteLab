package com.bodybth.notelab.core.pdf

import com.bodybth.notelab.core.model.TextAlignment
import java.text.Bidi

/**
 * Pure-Kotlin PDF text alignment, BiDi detection, Arabic contextual shaping (with Lam-Alef ligatures),
 * and visual run reordering for PDFBox export.
 *
 * Works identically on both Android devices and headless JVM unit tests.
 */
object PdfTextLayoutHelper {

    /**
     * Computes exact horizontal start X inside `[boxLeft, boxLeft + boxWidth]` matching Android
     * `StaticLayout` (`ALIGN_NORMAL`, `ALIGN_CENTER`, `ALIGN_OPPOSITE`).
     */
    fun computeAlignedLineX(
        boxLeft: Float,
        boxWidth: Float,
        lineWidth: Float,
        alignment: TextAlignment,
    ): Float {
        val clampedW = boxWidth.coerceAtLeast(1f)
        val clampedLine = lineWidth.coerceAtLeast(0f)
        return when (alignment) {
            TextAlignment.LEFT -> boxLeft
            TextAlignment.CENTER -> boxLeft + (clampedW - clampedLine) * 0.5f
            TextAlignment.RIGHT -> boxLeft + (clampedW - clampedLine)
        }
    }

    /**
     * Returns `true` when [text] contains Arabic, Hebrew, Syriac, or other RTL/BiDi characters
     * that raw PDFBox `showText()` cannot render without shaping & visual reordering.
     */
    fun requiresBidiOrArabicShaping(text: String): Boolean {
        if (text.isEmpty()) return false
        for (ch in text) {
            val code = ch.code
            if (
                code in 0x0590..0x05FF || // Hebrew
                code in 0x0600..0x06FF || // Arabic
                code in 0x0700..0x074F || // Syriac
                code in 0x0750..0x077F || // Arabic Supplement
                code in 0x08A0..0x08FF || // Arabic Extended-A
                code in 0xFB50..0xFDFF || // Arabic Presentation Forms-A
                code in 0xFE70..0xFEFF    // Arabic Presentation Forms-B
            ) {
                return true
            }
        }
        val chars = text.toCharArray()
        return Bidi.requiresBidi(chars, 0, chars.size)
    }

    /**
     * Shapes Arabic letters into connected Presentation Forms-B (including Lam-Alef ligatures)
     * and reorders logical runs into strict left-to-right visual order via [java.text.Bidi].
     *
     * Note: When a PDF font lacks Presentation Forms-B glyphs (e.g. modern HarfBuzz GSUB-only
     * Android system fonts), [PdfVectorStrokeWriter] renders the exact text box via Android
     * `StaticLayout` at 300 DPI so exported PDFs NEVER contain disconnected or reversed Arabic.
     */
    fun shapeArabicAndReorderVisual(logicalLine: String): String {
        if (logicalLine.isEmpty()) return logicalLine
        val shaped = shapeArabicLogical(logicalLine)
        return reorderVisualLtr(shaped)
    }

    /**
     * Applies Arabic contextual shaping (Android ICU when available, with a pure-Kotlin fallback
     * covering standard Arabic letters and Lam-Alef ligatures).
     */
    fun shapeArabicLogical(logical: String): String {
        if (logical.isEmpty()) return logical
        // Try Android API 24+ ICU ArabicShaping first (safe fallback on JVM where android.icu is absent)
        val icuShaped = runCatching {
            val cls = Class.forName("android.icu.text.ArabicShaping")
            val lettersShape = cls.getField("LETTERS_SHAPE").getInt(null)
            val logicalDir = cls.getField("TEXT_DIRECTION_LOGICAL").getInt(null)
            val instance = cls.getConstructor(Int::class.javaPrimitiveType).newInstance(lettersShape or logicalDir)
            cls.getMethod("shape", String::class.java).invoke(instance, logical) as? String
        }.getOrNull()
        if (!icuShaped.isNullOrEmpty()) return icuShaped

        return shapeArabicFallbackKotlin(logical)
    }

    private fun reorderVisualLtr(shapedLogical: String): String {
        val bidi = Bidi(shapedLogical, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
        val runCount = bidi.runCount
        if (runCount <= 1) {
            return if (bidi.baseIsLeftToRight() && bidi.getRunLevel(0) % 2 == 0) {
                shapedLogical
            } else {
                reverseWithMirroring(shapedLogical)
            }
        }

        val levels = ByteArray(runCount)
        val runs = arrayOfNulls<String>(runCount)
        for (i in 0 until runCount) {
            val start = bidi.getRunStart(i)
            val limit = bidi.getRunLimit(i)
            val level = bidi.getRunLevel(i)
            levels[i] = level.toByte()
            val slice = shapedLogical.substring(start, limit)
            runs[i] = if (level % 2 == 1) reverseWithMirroring(slice) else slice
        }
        Bidi.reorderVisually(levels, 0, runs, 0, runCount)
        val sb = StringBuilder(shapedLogical.length)
        for (run in runs) {
            if (run != null) sb.append(run)
        }
        return sb.toString()
    }

    private fun reverseWithMirroring(s: String): String {
        val sb = StringBuilder(s.length)
        for (i in s.length - 1 downTo 0) {
            sb.append(mirrorBracket(s[i]))
        }
        return sb.toString()
    }

    private fun mirrorBracket(ch: Char): Char = when (ch) {
        '(' -> ')'
        ')' -> '('
        '[' -> ']'
        ']' -> '['
        '{' -> '}'
        '}' -> '{'
        '<' -> '>'
        '>' -> '<'
        '«' -> '»'
        '»' -> '«'
        else -> ch
    }

    // ---- Pure-Kotlin Arabic Contextual Shaper (Presentation Forms-B + Lam-Alef ligatures) ----

    private data class ArabicForms(
        val isolated: Char,
        val finalForm: Char,
        val initial: Char?,
        val medial: Char?,
    ) {
        val connectsForward: Boolean get() = initial != null && medial != null
    }

    private val ARABIC_FORMS: Map<Char, ArabicForms> = mapOf(
        '\u0621' to ArabicForms('\uFE80', '\uFE80', null, null), // Hamza
        '\u0622' to ArabicForms('\uFE81', '\uFE82', null, null), // Alef Madda
        '\u0623' to ArabicForms('\uFE83', '\uFE84', null, null), // Alef Hamza Above
        '\u0624' to ArabicForms('\uFE85', '\uFE86', null, null), // Waw Hamza
        '\u0625' to ArabicForms('\uFE87', '\uFE88', null, null), // Alef Hamza Below
        '\u0626' to ArabicForms('\uFE89', '\uFE8A', '\uFE8B', '\uFE8C'), // Yeh Hamza
        '\u0627' to ArabicForms('\uFE8D', '\uFE8E', null, null), // Alef
        '\u0628' to ArabicForms('\uFE8F', '\uFE90', '\uFE91', '\uFE92'), // Beh
        '\u0629' to ArabicForms('\uFE93', '\uFE94', null, null), // Teh Marbuta
        '\u062A' to ArabicForms('\uFE95', '\uFE96', '\uFE97', '\uFE98'), // Teh
        '\u062B' to ArabicForms('\uFE99', '\uFE9A', '\uFE9B', '\uFE9C'), // Theh
        '\u062C' to ArabicForms('\uFE9D', '\uFE9E', '\uFE9F', '\uFEA0'), // Jeem
        '\u062D' to ArabicForms('\uFEA1', '\uFEA2', '\uFEA3', '\uFEA4'), // Hah
        '\u062E' to ArabicForms('\uFEA5', '\uFEA6', '\uFEA7', '\uFEA8'), // Khah
        '\u062F' to ArabicForms('\uFEA9', '\uFEAA', null, null), // Dal
        '\u0630' to ArabicForms('\uFEAB', '\uFEAC', null, null), // Thal
        '\u0631' to ArabicForms('\uFEAD', '\uFEAE', null, null), // Reh
        '\u0632' to ArabicForms('\uFEAF', '\uFEB0', null, null), // Zain
        '\u0633' to ArabicForms('\uFEB1', '\uFEB2', '\uFEB3', '\uFEB4'), // Seen
        '\u0634' to ArabicForms('\uFEB5', '\uFEB6', '\uFEB7', '\uFEB8'), // Sheen
        '\u0635' to ArabicForms('\uFEB9', '\uFEBA', '\uFEBB', '\uFEBC'), // Sad
        '\u0636' to ArabicForms('\uFEBD', '\uFEBE', '\uFEBF', '\uFEC0'), // Dad
        '\u0637' to ArabicForms('\uFEC1', '\uFEC2', '\uFEC3', '\uFEC4'), // Tah
        '\u0638' to ArabicForms('\uFEC5', '\uFEC6', '\uFEC7', '\uFEC8'), // Zah
        '\u0639' to ArabicForms('\uFEC9', '\uFECA', '\uFECB', '\uFECC'), // Ain
        '\u063A' to ArabicForms('\uFECD', '\uFECE', '\uFECF', '\uFED0'), // Ghain
        '\u0640' to ArabicForms('\u0640', '\u0640', '\u0640', '\u0640'), // Tatweel
        '\u0641' to ArabicForms('\uFED1', '\uFED2', '\uFED3', '\uFED4'), // Feh
        '\u0642' to ArabicForms('\uFED5', '\uFED6', '\uFED7', '\uFED8'), // Qaf
        '\u0643' to ArabicForms('\uFED9', '\uFEDA', '\uFEDB', '\uFEDC'), // Kaf
        '\u0644' to ArabicForms('\uFEDD', '\uFEDE', '\uFEDF', '\uFEE0'), // Lam
        '\u0645' to ArabicForms('\uFEE1', '\uFEE2', '\uFEE3', '\uFEE4'), // Meem
        '\u0646' to ArabicForms('\uFEE5', '\uFEE6', '\uFEE7', '\uFEE8'), // Noon
        '\u0647' to ArabicForms('\uFEE9', '\uFEEA', '\uFEEB', '\uFEEC'), // Heh
        '\u0648' to ArabicForms('\uFEED', '\uFEEE', null, null), // Waw
        '\u0649' to ArabicForms('\uFEEF', '\uFEF0', null, null), // Alef Maksura
        '\u064A' to ArabicForms('\uFEF1', '\uFEF2', '\uFEF3', '\uFEF4'), // Yeh
    )

    private fun isArabicDiacritic(ch: Char): Boolean {
        val c = ch.code
        return c in 0x064B..0x065F || c == 0x0670
    }

    private fun shapeArabicFallbackKotlin(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            val forms = ARABIC_FORMS[ch]
            if (forms == null) {
                sb.append(ch)
                i++
                continue
            }

            // Look back past diacritics for previous Arabic letter
            var prevIdx = i - 1
            while (prevIdx >= 0 && isArabicDiacritic(input[prevIdx])) prevIdx--
            val prevForms = if (prevIdx >= 0) ARABIC_FORMS[input[prevIdx]] else null
            val joinPrev = prevForms != null && prevForms.connectsForward

            // Handle mandatory Lam-Alef ligatures (لا, لأ, لإ, لآ)
            if (ch == '\u0644' && i + 1 < input.length) {
                val nextCh = input[i + 1]
                val ligature = when (nextCh) {
                    '\u0622' -> if (joinPrev) '\uFEF6' else '\uFEF5' // لآ
                    '\u0623' -> if (joinPrev) '\uFEF8' else '\uFEF7' // لأ
                    '\u0625' -> if (joinPrev) '\uFEFA' else '\uFEF9' // لإ
                    '\u0627' -> if (joinPrev) '\uFEFC' else '\uFEFB' // لا
                    else -> null
                }
                if (ligature != null) {
                    sb.append(ligature)
                    i += 2
                    continue
                }
            }

            // Look ahead past diacritics for next Arabic letter
            var nextIdx = i + 1
            while (nextIdx < input.length && isArabicDiacritic(input[nextIdx])) nextIdx++
            val nextForms = if (nextIdx < input.length) ARABIC_FORMS[input[nextIdx]] else null
            val joinNext = forms.connectsForward && nextForms != null

            val shapedChar = when {
                joinPrev && joinNext -> forms.medial ?: forms.finalForm
                joinPrev -> forms.finalForm
                joinNext -> forms.initial ?: forms.isolated
                else -> forms.isolated
            }
            sb.append(shapedChar)
            i++
        }
        return sb.toString()
    }
}
