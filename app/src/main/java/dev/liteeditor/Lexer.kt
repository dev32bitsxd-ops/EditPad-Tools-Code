package dev.liteeditor

/** Jenis token yang dihasilkan [Lexer]. */
object Tok {
    const val COMMENT = 1
    const val STRING = 2
    const val NUMBER = 3
    const val KEYWORD = 4
    const val TYPE = 5
    const val ANNOT = 6
    const val BAD_STRING = 7   // string yang tidak ditutup
    const val BAD_COMMENT = 8  // komentar blok yang tidak ditutup
}

fun interface TokenSink {
    fun token(kind: Int, start: Int, end: Int)
}

/**
 * Tokenizer sederhana tanpa state eksternal. Dipakai bersama oleh pewarna sintaks
 * (Highlighter) dan pemeriksa kode (Linter) agar keduanya konsisten.
 *
 * Token komentar dan string selalu dilaporkan (menentukan state), sedangkan token
 * lain (angka, kata kunci, tipe, anotasi) hanya dilaporkan bila berakhir setelah [emitFrom].
 */
class Lexer(private val lang: Language, private val src: String) {
    private val len = src.length

    fun scan(limit: Int, emitFrom: Int, sink: TokenSink) {
        val end = minOf(limit, len)
        when (lang.kind) {
            Kind.GENERIC -> scanGeneric(end, emitFrom, sink)
            Kind.MARKUP -> scanMarkup(end, emitFrom, sink)
            Kind.MARKDOWN -> scanMarkdown(end, sink)
            Kind.PLAIN -> Unit
        }
    }

    private fun isIdentStart(c: Char) = c.isLetter() || c == '_'

    private fun isIdentPart(c: Char) = c.isLetterOrDigit() || c == '_' || (lang.identExtra.isNotEmpty() && lang.identExtra.indexOf(c) >= 0)

    // ------------------------------------------------------------------ GENERIC

    private fun scanGeneric(limit: Int, emitFrom: Int, sink: TokenSink) {
        val bs = lang.blockStart
        val be = lang.blockEnd
        var i = 0
        var lastSig = '\n'
        while (i < limit) {
            val c = src[i]
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                i++
                continue
            }

            // Komentar blok
            if (bs != null && be != null && src.startsWith(bs, i)) {
                val close = src.indexOf(be, i + bs.length)
                if (close < 0) {
                    sink.token(Tok.BAD_COMMENT, i, len)
                    i = len
                } else {
                    sink.token(Tok.COMMENT, i, close + be.length)
                    i = close + be.length
                }
                continue
            }

            // Komentar baris
            var isLineComment = false
            for (lc in lang.lineComments) {
                if (!src.startsWith(lc, i)) continue
                if (lc == "#" && i > 0) {
                    val p = src[i - 1]
                    if (p.isLetterOrDigit() || p == '$' || p == '{') continue
                }
                isLineComment = true
                break
            }
            if (isLineComment) {
                var e = src.indexOf('\n', i)
                if (e < 0) e = len
                sink.token(Tok.COMMENT, i, e)
                i = e
                continue
            }

            // String triple-quote
            if (lang.tripleQuotes && (c == '"' || c == '\'') && i + 2 < len && src[i + 1] == c && src[i + 2] == c) {
                val delim = "$c$c$c"
                val close = src.indexOf(delim, i + 3)
                if (close < 0) {
                    sink.token(if (lang.flagUnterminated) Tok.BAD_STRING else Tok.STRING, i, len)
                    i = len
                } else {
                    sink.token(Tok.STRING, i, close + 3)
                    i = close + 3
                }
                lastSig = '"'
                continue
            }

            // String biasa
            if (lang.quotes.indexOf(c) >= 0 || (lang.backtick && c == '`')) {
                val multi = lang.multilineStrings || c == '`'
                val escapes = !(c == '`' && lang.name == "Go")
                var j = i + 1
                var closed = false
                while (j < len) {
                    val ch = src[j]
                    if (escapes && ch == '\\') {
                        j += 2
                        continue
                    }
                    if (ch == c) {
                        closed = true
                        j++
                        break
                    }
                    if (ch == '\n' && !multi) break
                    j++
                }
                if (j > len) j = len
                val kind = if (closed || !lang.flagUnterminated) Tok.STRING else Tok.BAD_STRING
                sink.token(kind, i, j)
                i = j
                lastSig = '"'
                continue
            }

            // Literal regex (JS/TS)
            if (lang.regexLiterals && c == '/' && "(,=:[!&|?{};\n".indexOf(lastSig) >= 0) {
                var j = i + 1
                var inClass = false
                var closed = false
                while (j < len) {
                    val ch = src[j]
                    if (ch == '\\') {
                        j += 2
                        continue
                    }
                    if (ch == '\n') break
                    if (ch == '[') inClass = true
                    else if (ch == ']') inClass = false
                    else if (ch == '/' && !inClass) {
                        j++
                        while (j < len && src[j].isLetter()) j++
                        closed = true
                        break
                    }
                    j++
                }
                if (closed) {
                    sink.token(Tok.STRING, i, j)
                    i = j
                    lastSig = '"'
                    continue
                }
            }

            // Angka
            if (c in '0'..'9') {
                var j = i + 1
                while (j < len) {
                    val ch = src[j]
                    if (ch == '.') {
                        if (j + 1 < len && src[j + 1] == '.') break
                        j++
                    } else if (ch.isLetterOrDigit() || ch == '_') {
                        j++
                    } else break
                }
                if (j > emitFrom) sink.token(Tok.NUMBER, i, j)
                i = j
                lastSig = '0'
                continue
            }

            // Anotasi / variabel berawalan khusus
            if (lang.annotationPrefix != '\u0000' && c == lang.annotationPrefix && i + 1 < len && isIdentStart(src[i + 1])) {
                var j = i + 2
                while (j < len && isIdentPart(src[j])) j++
                if (j > emitFrom) sink.token(Tok.ANNOT, i, j)
                i = j
                lastSig = 'a'
                continue
            }

            // Identifier / kata kunci
            if (isIdentStart(c)) {
                var j = i + 1
                while (j < len && isIdentPart(src[j])) j++
                if (j > emitFrom) {
                    val raw = src.substring(i, j)
                    val w = if (lang.ignoreCase) raw.lowercase() else raw
                    val kind = when {
                        w in lang.keywordSet -> Tok.KEYWORD
                        w in lang.typeSet -> Tok.TYPE
                        lang.capsAreTypes && raw.length > 1 && raw[0].isUpperCase() && raw.any { it.isLowerCase() } -> Tok.TYPE
                        else -> 0
                    }
                    if (kind != 0) sink.token(kind, i, j)
                }
                i = j
                lastSig = 'a'
                continue
            }

            lastSig = c
            i++
        }
    }

    // ------------------------------------------------------------------- MARKUP

    private fun isNameChar(c: Char) = c.isLetterOrDigit() || c == '-' || c == '_' || c == ':' || c == '.'

    private fun scanMarkup(limit: Int, emitFrom: Int, sink: TokenSink) {
        var i = 0
        while (i < limit) {
            val lt = src.indexOf('<', i)
            if (lt < 0 || lt >= limit) return
            i = lt

            if (src.startsWith("<!--", i)) {
                val close = src.indexOf("-->", i + 4)
                if (close < 0) {
                    sink.token(Tok.BAD_COMMENT, i, len)
                    return
                }
                sink.token(Tok.COMMENT, i, close + 3)
                i = close + 3
                continue
            }

            if (i + 1 < len && (src[i + 1] == '?' || src[i + 1] == '!')) {
                var e = src.indexOf('>', i)
                e = if (e < 0) len else e + 1
                if (e > emitFrom) sink.token(Tok.ANNOT, i, e)
                i = e
                continue
            }

            var j = i + 1
            if (j < len && src[j] == '/') j++
            val nameStart = j
            while (j < len && isNameChar(src[j])) j++
            if (j == nameStart) {
                i++
                continue
            }
            if (j > emitFrom) sink.token(Tok.KEYWORD, i, j)

            while (j < len && src[j] != '>') {
                val ch = src[j]
                if (ch == '"' || ch == '\'') {
                    val close = src.indexOf(ch, j + 1)
                    val e = if (close < 0) len else close + 1
                    sink.token(if (close < 0) Tok.BAD_STRING else Tok.STRING, j, e)
                    j = e
                } else if (ch.isLetter() || ch == '_' || ch == ':' || ch == '@') {
                    var k = j + 1
                    while (k < len && isNameChar(src[k])) k++
                    if (k > emitFrom) sink.token(Tok.TYPE, j, k)
                    j = k
                } else {
                    j++
                }
            }
            if (j < len) {
                if (j + 1 > emitFrom) sink.token(Tok.KEYWORD, j, j + 1)
                j++
            }
            i = j
        }
    }

    // ----------------------------------------------------------------- MARKDOWN

    private fun scanMarkdown(limit: Int, sink: TokenSink) {
        var i = 0
        var fence = false
        while (i < limit) {
            var e = src.indexOf('\n', i)
            if (e < 0) e = len
            var k = i
            while (k < e && (src[k] == ' ' || src[k] == '\t')) k++
            val isFence = src.startsWith("```", k) || src.startsWith("~~~", k)
            when {
                isFence -> {
                    sink.token(Tok.ANNOT, i, e)
                    fence = !fence
                }
                fence -> sink.token(Tok.STRING, i, e)
                k < e && src[k] == '#' -> sink.token(Tok.KEYWORD, i, e)
                k < e && src[k] == '>' -> sink.token(Tok.COMMENT, i, e)
                else -> {
                    var p = i
                    while (p < e) {
                        val open = src.indexOf('`', p)
                        if (open < 0 || open >= e) break
                        val close = src.indexOf('`', open + 1)
                        if (close < 0 || close >= e) break
                        sink.token(Tok.STRING, open, close + 1)
                        p = close + 1
                    }
                }
            }
            i = e + 1
        }
    }
}
