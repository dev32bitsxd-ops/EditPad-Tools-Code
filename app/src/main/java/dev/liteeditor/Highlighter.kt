package dev.liteeditor

import android.content.Context
import android.text.Editable
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.content.ContextCompat

/** Span pewarna sintaks; dipisahkan dari span lain agar mudah dibersihkan. */
class SyntaxSpan(color: Int) : ForegroundColorSpan(color)

/** Warna sintaks dari resource (otomatis berbeda di mode terang/gelap). */
class Palette(ctx: Context) {
    val keyword = ContextCompat.getColor(ctx, R.color.syn_keyword)
    val type = ContextCompat.getColor(ctx, R.color.syn_type)
    val string = ContextCompat.getColor(ctx, R.color.syn_string)
    val number = ContextCompat.getColor(ctx, R.color.syn_number)
    val comment = ContextCompat.getColor(ctx, R.color.syn_comment)
    val annotation = ContextCompat.getColor(ctx, R.color.syn_annotation)

    val editorFg = ContextCompat.getColor(ctx, R.color.editor_fg)
    val currentLine = ContextCompat.getColor(ctx, R.color.editor_cursor_line)
    val gutterBg = ContextCompat.getColor(ctx, R.color.gutter_bg)
    val gutterFg = ContextCompat.getColor(ctx, R.color.gutter_fg)
    val divider = ContextCompat.getColor(ctx, R.color.panel_divider)

    val error = ContextCompat.getColor(ctx, R.color.sev_error)
    val warning = ContextCompat.getColor(ctx, R.color.sev_warning)
    val info = ContextCompat.getColor(ctx, R.color.sev_info)

    fun colorFor(kind: Int): Int = when (kind) {
        Tok.COMMENT, Tok.BAD_COMMENT -> comment
        Tok.STRING, Tok.BAD_STRING -> string
        Tok.NUMBER -> number
        Tok.KEYWORD -> keyword
        Tok.TYPE -> type
        Tok.ANNOT -> annotation
        else -> editorFg
    }
}

/**
 * Memberi warna hanya pada jendela teks yang terlihat (plus margin), sehingga tetap
 * cepat untuk file besar. State komentar/string dihitung dengan memindai dari awal
 * tanpa membuat span di luar jendela.
 */
class Highlighter(private val palette: Palette) {

    fun highlight(text: Editable, lang: Language, windowStart: Int, windowEnd: Int) {
        val ws = windowStart.coerceIn(0, text.length)
        val we = windowEnd.coerceIn(ws, text.length)

        for (span in text.getSpans(ws, we, SyntaxSpan::class.java)) text.removeSpan(span)
        if (lang.kind == Kind.PLAIN || we <= ws) return

        val src = text.toString()
        Lexer(lang, src).scan(we, ws) { kind, start, end ->
            val a = maxOf(start, ws)
            val b = minOf(end, we)
            if (b > a) text.setSpan(SyntaxSpan(palette.colorFor(kind)), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun clear(text: Editable) {
        for (span in text.getSpans(0, text.length, SyntaxSpan::class.java)) text.removeSpan(span)
    }
}
