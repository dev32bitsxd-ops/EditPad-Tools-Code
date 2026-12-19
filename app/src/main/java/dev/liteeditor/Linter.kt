package dev.liteeditor

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.StringReader

enum class Severity(val label: String) {
    ERROR("ERROR"),
    WARNING("WARNING"),
    INFO("INFO"),
}

data class Diagnostic(
    val severity: Severity,
    val message: String,
    val line: Int,
    val column: Int,
    val offset: Int,
)

/**
 * Pemeriksa kode ringan (tanpa kompiler). Menghasilkan daftar error/warning/info:
 * - error: kurung tidak seimbang, string/komentar tidak ditutup, JSON/XML tidak valid,
 *   indentasi Python salah
 * - warning: praktik berisiko per bahasa, indentasi campuran, spasi di akhir baris
 * - info: baris terlalu panjang, TODO/FIXME, file tanpa baris baru di akhir
 *
 * Aman dipanggil dari thread latar belakang.
 */
class Linter(private val src: String, private val lang: Language) {

    private val len = src.length
    private val out = ArrayList<Diagnostic>()
    private val lineStarts: IntArray

    // Rentang komentar/string (start, end, kind), diurutkan menurut posisi.
    private var skips = IntArray(192)
    private var skipCount = 0

    init {
        var n = 1
        for (ch in src) if (ch == '\n') n++
        lineStarts = IntArray(n)
        var k = 1
        for (i in src.indices) if (src[i] == '\n') lineStarts[k++] = i + 1
    }

    fun run(): List<Diagnostic> {
        if (len == 0) return emptyList()

        when (lang.name) {
            "JSON" -> checkJson()
            "XML" -> {
                collectSkips()
                checkXml()
            }
            "HTML" -> {
                collectSkips()
                checkHtml()
            }
            else -> if (lang.kind == Kind.GENERIC) {
                collectSkips()
                if (lang.checkBrackets) bracketPass()
                ruleChecks()
            }
        }
        styleChecks()
        todoChecks()

        out.sortWith(compareBy<Diagnostic>({ it.severity.ordinal }, { it.offset }))
        if (out.size > MAX_DIAGNOSTICS) out.subList(MAX_DIAGNOSTICS, out.size).clear()
        return out
    }

    // ---------------------------------------------------------------- utilitas

    private fun lineOf(offset: Int): Int {
        var lo = 0
        var hi = lineStarts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (lineStarts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo + 1
    }

    private fun add(sev: Severity, msg: String, offset: Int) {
        val o = offset.coerceIn(0, len)
        val line = lineOf(o)
        out.add(Diagnostic(sev, msg, line, o - lineStarts[line - 1] + 1, o))
    }

    private fun addSkip(start: Int, end: Int, kind: Int) {
        if (skipCount * 3 + 3 > skips.size) skips = skips.copyOf(skips.size * 2)
        skips[skipCount * 3] = start
        skips[skipCount * 3 + 1] = end
        skips[skipCount * 3 + 2] = kind
        skipCount++
    }

    private fun skipStart(i: Int) = skips[i * 3]
    private fun skipEnd(i: Int) = skips[i * 3 + 1]
    private fun skipKind(i: Int) = skips[i * 3 + 2]

    private fun collectSkips() {
        val badString = if (lang.kind == Kind.MARKUP) "Nilai atribut tidak ditutup dengan tanda kutip" else "String tidak ditutup sebelum akhir baris"
        Lexer(lang, src).scan(len, 0) { kind, start, end ->
            when (kind) {
                Tok.COMMENT, Tok.STRING -> addSkip(start, end, kind)
                Tok.BAD_STRING -> {
                    addSkip(start, end, Tok.STRING)
                    add(Severity.ERROR, badString, start)
                }
                Tok.BAD_COMMENT -> {
                    addSkip(start, end, Tok.COMMENT)
                    add(Severity.ERROR, "Komentar tidak ditutup", start)
                }
            }
        }
    }

    // -------------------------------------------------------------------- JSON

    private fun checkJson() {
        val err = JsonCheck(src).validate()
        if (err != null) add(Severity.ERROR, err.message ?: "JSON tidak valid", err.at)
    }

    private class JsonErr(val at: Int, message: String) : RuntimeException(message)

    private class JsonCheck(private val s: String) {
        private var pos = 0

        fun validate(): JsonErr? {
            return try {
                skipWs()
                if (pos >= s.length) throw JsonErr(0, "Dokumen JSON kosong")
                value(0)
                skipWs()
                if (pos < s.length) throw JsonErr(pos, "Karakter tak terduga setelah nilai JSON: '${s[pos]}'")
                null
            } catch (e: JsonErr) {
                e
            }
        }

        private fun skipWs() {
            while (pos < s.length && (s[pos] == ' ' || s[pos] == '\t' || s[pos] == '\n' || s[pos] == '\r')) pos++
        }

        private fun value(depth: Int) {
            if (depth > 200) throw JsonErr(pos, "Struktur JSON terlalu dalam")
            if (pos >= s.length) throw JsonErr(pos, "Nilai JSON tidak lengkap (akhir file)")
            when (val c = s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true")
                'f' -> lit("false")
                'n' -> lit("null")
                else -> when {
                    c == '-' || c in '0'..'9' -> num()
                    c == '\'' -> throw JsonErr(pos, "JSON memerlukan tanda kutip ganda (\"), bukan tanda kutip tunggal")
                    c == '/' -> throw JsonErr(pos, "JSON standar tidak mengizinkan komentar")
                    else -> throw JsonErr(pos, "Karakter tak terduga '$c'; diharapkan nilai JSON")
                }
            }
        }

        private fun obj(depth: Int) {
            val open = pos
            pos++
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return
            }
            while (true) {
                skipWs()
                if (pos >= s.length) throw JsonErr(open, "Objek '{' tidak ditutup")
                if (s[pos] != '"') {
                    if (s[pos] == '}') throw JsonErr(pos, "Koma berlebih sebelum '}'")
                    throw JsonErr(pos, "Kunci objek harus berupa string dalam tanda kutip ganda")
                }
                str()
                skipWs()
                if (pos >= s.length || s[pos] != ':') throw JsonErr(pos, "Diharapkan ':' setelah kunci objek")
                pos++
                skipWs()
                value(depth + 1)
                skipWs()
                if (pos >= s.length) throw JsonErr(open, "Objek '{' tidak ditutup")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return
                    }
                    else -> throw JsonErr(pos, "Diharapkan ',' atau '}' tetapi ditemukan '${s[pos]}'")
                }
            }
        }

        private fun arr(depth: Int) {
            val open = pos
            pos++
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return
            }
            while (true) {
                skipWs()
                if (pos >= s.length) throw JsonErr(open, "Array '[' tidak ditutup")
                if (s[pos] == ']') throw JsonErr(pos, "Koma berlebih sebelum ']'")
                value(depth + 1)
                skipWs()
                if (pos >= s.length) throw JsonErr(open, "Array '[' tidak ditutup")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return
                    }
                    else -> throw JsonErr(pos, "Diharapkan ',' atau ']' tetapi ditemukan '${s[pos]}'")
                }
            }
        }

        private fun str() {
            val start = pos
            pos++
            while (true) {
                if (pos >= s.length) throw JsonErr(start, "String tidak ditutup")
                val c = s[pos]
                when {
                    c == '"' -> {
                        pos++
                        return
                    }
                    c == '\n' -> throw JsonErr(start, "String tidak ditutup sebelum akhir baris")
                    c == '\\' -> {
                        pos++
                        if (pos >= s.length) throw JsonErr(start, "String tidak ditutup")
                        val e = s[pos]
                        if ("\"\\/bfnrt".indexOf(e) >= 0) {
                            pos++
                        } else if (e == 'u') {
                            for (k in 1..4) {
                                val h = if (pos + k < s.length) s[pos + k] else ' '
                                if (!(h in '0'..'9' || h in 'a'..'f' || h in 'A'..'F')) {
                                    throw JsonErr(pos - 1, "Escape \\u harus diikuti 4 digit heksadesimal")
                                }
                            }
                            pos += 5
                        } else {
                            throw JsonErr(pos - 1, "Escape tidak valid '\\$e'")
                        }
                    }
                    c < ' ' -> throw JsonErr(pos, "Karakter kontrol harus di-escape di dalam string")
                    else -> pos++
                }
            }
        }

        private fun num() {
            val start = pos
            if (s[pos] == '-') pos++
            if (pos >= s.length) throw JsonErr(start, "Angka tidak lengkap")
            if (s[pos] == '0') {
                pos++
            } else if (s[pos] in '1'..'9') {
                while (pos < s.length && s[pos] in '0'..'9') pos++
            } else {
                throw JsonErr(start, "Angka tidak valid")
            }
            if (pos < s.length && s[pos] == '.') {
                pos++
                val d = pos
                while (pos < s.length && s[pos] in '0'..'9') pos++
                if (pos == d) throw JsonErr(start, "Angka tidak valid: digit pecahan hilang")
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                val d = pos
                while (pos < s.length && s[pos] in '0'..'9') pos++
                if (pos == d) throw JsonErr(start, "Angka tidak valid: digit eksponen hilang")
            }
        }

        private fun lit(word: String) {
            if (s.startsWith(word, pos)) {
                pos += word.length
            } else {
                throw JsonErr(pos, "Nilai tidak dikenal; maksudnya '$word'?")
            }
        }
    }

    // --------------------------------------------------------------- XML / HTML

    private fun checkXml() {
        try {
            val p = Xml.newPullParser()
            p.setInput(StringReader(src))
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                // hanya membaca untuk memvalidasi struktur
            }
        } catch (e: XmlPullParserException) {
            val ln = e.lineNumber
            val col = e.columnNumber
            val offset = if (ln >= 1 && ln <= lineStarts.size) lineStarts[ln - 1] + (if (col >= 1) col - 1 else 0) else 0
            val msg = (e.message ?: "XML tidak valid").substringBefore(" (position:").substringBefore(" @")
            add(Severity.ERROR, msg, offset)
        } catch (e: Exception) {
            add(Severity.ERROR, "XML tidak dapat dibaca: ${e.message}", 0)
        }
    }

    private fun checkHtml() {
        val stack = ArrayList<String>()
        val offsets = ArrayList<Int>()
        var i = 0
        while (i < len) {
            val lt = src.indexOf('<', i)
            if (lt < 0) break
            if (src.startsWith("<!--", lt)) {
                val e = src.indexOf("-->", lt + 4)
                if (e < 0) break // sudah dilaporkan oleh collectSkips()
                i = e + 3
                continue
            }
            if (lt + 1 < len && (src[lt + 1] == '!' || src[lt + 1] == '?')) {
                val gt = src.indexOf('>', lt)
                i = if (gt < 0) len else gt + 1
                continue
            }
            var j = lt + 1
            val closing = j < len && src[j] == '/'
            if (closing) j++
            val nameStart = j
            while (j < len && (src[j].isLetterOrDigit() || src[j] == '-' || src[j] == ':')) j++
            if (j == nameStart) {
                i = lt + 1
                continue
            }
            val name = src.substring(nameStart, j).lowercase()

            var k = j
            var quote = '\u0000'
            while (k < len) {
                val ch = src[k]
                if (quote != '\u0000') {
                    if (ch == quote) quote = '\u0000'
                } else if (ch == '"' || ch == '\'') {
                    quote = ch
                } else if (ch == '>') {
                    break
                }
                k++
            }
            if (k >= len) {
                add(Severity.ERROR, "Tag <$name> tidak diakhiri dengan '>'", lt)
                break
            }
            val selfClose = src[k - 1] == '/'
            i = k + 1

            if (!closing) {
                if (name == "script" || name == "style") {
                    val ce = src.indexOf("</$name", i, ignoreCase = true)
                    if (ce < 0) {
                        add(Severity.WARNING, "Tag <$name> tidak ditutup", lt)
                        break
                    }
                    val gt = src.indexOf('>', ce)
                    i = if (gt < 0) len else gt + 1
                    continue
                }
                if (!selfClose && name !in HTML_VOID) {
                    stack.add(name)
                    offsets.add(lt)
                }
            } else {
                val idx = stack.lastIndexOf(name)
                if (idx < 0) {
                    add(Severity.WARNING, "Tag penutup </$name> tidak punya tag pembuka", lt)
                } else {
                    for (m in stack.size - 1 downTo idx + 1) {
                        if (stack[m] !in HTML_OPTIONAL_END) add(Severity.WARNING, "Tag <${stack[m]}> tidak ditutup", offsets[m])
                    }
                    while (stack.size > idx) {
                        stack.removeAt(stack.size - 1)
                        offsets.removeAt(offsets.size - 1)
                    }
                }
            }
        }
        for (m in stack.indices) {
            if (stack[m] !in HTML_OPTIONAL_END) add(Severity.WARNING, "Tag <${stack[m]}> tidak ditutup", offsets[m])
        }
    }

    // ------------------------------------------------- kurung & indentasi Python

    private fun matches(open: Char, close: Char) =
        (open == '(' && close == ')') || (open == '[' && close == ']') || (open == '{' && close == '}')

    private fun bracketPass() {
        val stack = ArrayList<Int>()
        val py = lang.isPython
        val indents = ArrayList<Int>()
        indents.add(0)

        var sp = 0
        var i = 0
        var lastSig = '\u0000'
        var newLine = true
        var pendingCont = false
        var contBackslash = false

        while (i < len) {
            if (newLine) {
                newLine = false
                if (py && stack.isEmpty() && !contBackslash) {
                    var k = i
                    var w = 0
                    while (k < len && (src[k] == ' ' || src[k] == '\t')) {
                        w = if (src[k] == '\t') (w / 8 + 1) * 8 else w + 1
                        k++
                    }
                    val blank = k >= len || src[k] == '\n' || src[k] == '\r'
                    val commentOnly = !blank && sp < skipCount && skipStart(sp) == k && skipKind(sp) == Tok.COMMENT
                    if (!blank && !commentOnly) pythonIndent(k, w, lastSig, indents)
                }
                contBackslash = false
            }

            if (sp < skipCount && i >= skipStart(sp)) {
                val e = skipEnd(sp)
                if (skipKind(sp) == Tok.STRING) lastSig = '"'
                i = if (e > i) e else i + 1
                sp++
                continue
            }

            val c = src[i]
            when (c) {
                '\n' -> {
                    contBackslash = pendingCont
                    pendingCont = false
                    newLine = true
                    i++
                    continue
                }
                ' ', '\t', '\r' -> {
                    i++
                    continue
                }
                '\\' -> {
                    if (py) {
                        val n1 = if (i + 1 < len) src[i + 1] else ' '
                        if (n1 == '\n' || (n1 == '\r' && i + 2 < len && src[i + 2] == '\n')) pendingCont = true
                    }
                }
                '(', '[', '{' -> stack.add(i)
                ')', ']', '}' -> {
                    if (stack.isEmpty()) {
                        add(Severity.ERROR, "Tanda kurung penutup '$c' tidak memiliki pasangan", i)
                    } else {
                        val o = stack[stack.size - 1]
                        if (matches(src[o], c)) {
                            stack.removeAt(stack.size - 1)
                        } else {
                            add(Severity.ERROR, "'$c' tidak cocok dengan '${src[o]}' pada baris ${lineOf(o)}", i)
                            var idx = -1
                            for (q in stack.indices.reversed()) {
                                if (matches(src[stack[q]], c)) {
                                    idx = q
                                    break
                                }
                            }
                            if (idx >= 0) while (stack.size > idx) stack.removeAt(stack.size - 1)
                        }
                    }
                }
            }
            lastSig = c
            i++
        }

        var reported = 0
        for (o in stack) {
            if (reported++ >= 20) break
            add(Severity.ERROR, "Tanda kurung '${src[o]}' tidak ditutup", o)
        }
        if (py && lastSig == ':') add(Severity.ERROR, "Diharapkan blok yang diindentasi setelah ':' di akhir file", len)
    }

    private fun pythonIndent(offset: Int, width: Int, lastSig: Char, indents: ArrayList<Int>) {
        val top = indents[indents.size - 1]
        when {
            width > top -> {
                if (lastSig != ':') add(Severity.ERROR, "Indentasi tidak terduga", offset)
                indents.add(width)
            }
            width < top -> {
                while (indents.size > 1 && indents[indents.size - 1] > width) indents.removeAt(indents.size - 1)
                if (indents[indents.size - 1] != width) {
                    add(Severity.ERROR, "Unindent tidak cocok dengan level indentasi mana pun", offset)
                    indents.add(width)
                } else if (lastSig == ':') {
                    add(Severity.ERROR, "Diharapkan blok yang diindentasi setelah ':'", offset)
                }
            }
            else -> if (lastSig == ':') add(Severity.ERROR, "Diharapkan blok yang diindentasi setelah ':'", offset)
        }
    }

    // ------------------------------------------------------------ aturan bahasa

    private class Rule(val langs: Set<String>, val regex: Regex, val severity: Severity, val message: String)

    /** Salinan teks dengan isi string dan komentar diganti spasi (posisi tetap). */
    private fun codeOnly(): String {
        val ch = src.toCharArray()
        for (k in 0 until skipCount) {
            for (p in skipStart(k) until minOf(skipEnd(k), len)) {
                if (ch[p] != '\n' && ch[p] != '\r') ch[p] = ' '
            }
        }
        return String(ch)
    }

    private fun ruleChecks() {
        val code = codeOnly()

        for (r in RULES) {
            if (lang.name !in r.langs) continue
            var count = 0
            for (m in r.regex.findAll(code)) {
                add(r.severity, r.message, m.range.first)
                if (++count >= 50) break
            }
        }

        if (lang.name == "SQL") {
            var s = 0
            while (s <= code.length) {
                var e = code.indexOf(';', s)
                if (e < 0) e = code.length
                val seg = code.substring(s, e)
                val m = SQL_DML.find(seg)
                if (m != null && !SQL_WHERE.containsMatchIn(seg)) {
                    val g = m.groups[1]!!
                    add(Severity.WARNING, "'${g.value.lowercase().trim()}' tanpa WHERE akan memengaruhi semua baris", s + g.range.first)
                }
                s = e + 1
            }
        }

        if (lang.name == "Shell" && !src.startsWith("#!")) {
            add(Severity.INFO, "Skrip tidak diawali shebang (mis. #!/bin/sh)", 0)
        }
    }

    // ----------------------------------------------------------- gaya penulisan

    private fun styleChecks() {
        val checkLong = lang.kind == Kind.GENERIC && lang.name != "JSON"
        val checkTrailing = lang.kind != Kind.MARKDOWN
        val checkMixed = lang.kind == Kind.GENERIC || lang.kind == Kind.MARKUP
        val yaml = lang.name == "YAML"

        var trailing = 0
        var mixed = 0
        var long = 0
        var yamlTabs = 0

        var ls = 0
        while (ls <= len) {
            var le = src.indexOf('\n', ls)
            if (le < 0) le = len
            var end = le
            if (end > ls && src[end - 1] == '\r') end--

            if (checkTrailing && trailing < 100 && end > ls && (src[end - 1] == ' ' || src[end - 1] == '\t')) {
                var t = end
                while (t > ls && (src[t - 1] == ' ' || src[t - 1] == '\t')) t--
                // lewati baris yang hanya berisi spasi
                if (t > ls) {
                    add(Severity.WARNING, "Spasi berlebih di akhir baris", t)
                    trailing++
                }
            }

            if (checkMixed || yaml) {
                var p = ls
                var hasTab = false
                var hasSpace = false
                while (p < end && (src[p] == ' ' || src[p] == '\t')) {
                    if (src[p] == '\t') hasTab = true else hasSpace = true
                    p++
                }
                if (p < end) {
                    if (yaml && hasTab && yamlTabs < 50) {
                        add(Severity.ERROR, "YAML tidak mengizinkan tab untuk indentasi", ls)
                        yamlTabs++
                    } else if (checkMixed && hasTab && hasSpace && mixed < 100) {
                        add(Severity.WARNING, "Indentasi mencampur tab dan spasi", ls)
                        mixed++
                    }
                }
            }

            if (checkLong && long < 100 && end - ls > MAX_LINE) {
                add(Severity.INFO, "Baris terlalu panjang (${end - ls} karakter; disarankan maks $MAX_LINE)", ls + MAX_LINE)
                long++
            }
            ls = le + 1
        }

        if (!src.endsWith("\n")) add(Severity.INFO, "File tidak diakhiri baris baru", len)
    }

    private fun todoChecks() {
        var count = 0
        fun scan(text: String, base: Int) {
            for (m in TODO_RE.findAll(text)) {
                if (count++ >= 50) return
                val detail = m.groupValues[2].trim().take(70)
                add(Severity.INFO, if (detail.isEmpty()) m.groupValues[1] else "${m.groupValues[1]}: $detail", base + m.range.first)
            }
        }
        if (lang.kind == Kind.GENERIC || lang.kind == Kind.MARKUP) {
            for (k in 0 until skipCount) {
                if (skipKind(k) == Tok.COMMENT) scan(src.substring(skipStart(k), minOf(skipEnd(k), len)), skipStart(k))
            }
        } else {
            scan(src, 0)
        }
    }

    companion object {
        private const val MAX_DIAGNOSTICS = 500
        private const val MAX_LINE = 120

        private val TODO_RE = Regex("\\b(TODO|FIXME|HACK|XXX)\\b[: \\t]*(.*)")
        private val SQL_DML = Regex("^\\s*(delete\\s+from|update)\\b", RegexOption.IGNORE_CASE)
        private val SQL_WHERE = Regex("\\bwhere\\b", RegexOption.IGNORE_CASE)

        private val HTML_VOID = setOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr",
        )
        private val HTML_OPTIONAL_END = setOf(
            "p", "li", "dt", "dd", "tr", "td", "th", "thead", "tbody", "tfoot", "option", "colgroup", "body", "html", "head",
        )

        private val JS = setOf("JavaScript", "TypeScript")

        private val RULES = listOf(
            Rule(setOf("Kotlin"), Regex("!!"), Severity.WARNING, "Operator !! dapat memicu NullPointerException; pertimbangkan ?. atau ?:"),
            Rule(setOf("Kotlin"), Regex("\\bTODO\\s*\\("), Severity.WARNING, "TODO() akan melempar NotImplementedError saat dijalankan"),
            Rule(setOf("Java"), Regex("\\bSystem\\.out\\.print(ln)?\\b"), Severity.INFO, "Gunakan logger alih-alih System.out"),
            Rule(setOf("Java", "Kotlin"), Regex("\\.printStackTrace\\s*\\(\\s*\\)"), Severity.INFO, "printStackTrace() sebaiknya diganti logging"),
            Rule(setOf("Python"), Regex("^[ \\t]*except[ \\t]*:", RegexOption.MULTILINE), Severity.WARNING, "'except:' menangkap semua exception; sebutkan tipenya"),
            Rule(setOf("Python"), Regex("[=!]=[ \\t]*None\\b"), Severity.WARNING, "Bandingkan dengan None memakai 'is' / 'is not'"),
            Rule(JS, Regex("\\bvar\\s+\\w"), Severity.INFO, "Gunakan let/const alih-alih var"),
            Rule(JS, Regex("(?<![=!<>])(==|!=)(?!=)"), Severity.INFO, "Gunakan === / !== untuk perbandingan ketat"),
            Rule(JS, Regex("\\bdebugger\\b"), Severity.WARNING, "Pernyataan debugger tertinggal"),
            Rule(JS, Regex("\\bconsole\\.(log|debug)\\b"), Severity.INFO, "console.log tertinggal di kode"),
            Rule(setOf("C", "C++"), Regex("\\bgets\\s*\\("), Severity.ERROR, "gets() tidak aman dan dihapus di C11; gunakan fgets()"),
            Rule(setOf("C", "C++"), Regex("\\b(strcpy|strcat|sprintf)\\s*\\("), Severity.WARNING, "Fungsi ini rawan buffer overflow; pakai strncpy/strncat/snprintf"),
            Rule(setOf("PHP"), Regex("\\beval\\s*\\("), Severity.WARNING, "eval() berisiko keamanan"),
            Rule(setOf("PHP"), Regex("\\bmysql_\\w+\\s*\\("), Severity.WARNING, "Fungsi mysql_* sudah dihapus; gunakan mysqli atau PDO"),
            Rule(setOf("Rust"), Regex("\\.unwrap\\s*\\(\\s*\\)"), Severity.INFO, "unwrap() dapat menyebabkan panic; tangani Err/None"),
            Rule(setOf("SQL"), Regex("select\\s+\\*", RegexOption.IGNORE_CASE), Severity.INFO, "Hindari SELECT *; sebutkan kolom yang dibutuhkan"),
        )
    }
}
