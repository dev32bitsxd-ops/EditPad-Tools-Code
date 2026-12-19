package dev.liteeditor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import androidx.appcompat.widget.AppCompatEditText

/**
 * EditText untuk kode: nomor baris, sorotan baris aktif, pewarnaan sintaks (hanya area
 * yang terlihat), auto-indent, pasangan kurung otomatis, serta undo/redo sendiri.
 */
class CodeEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : AppCompatEditText(context, attrs) {

    var language: Language = Languages.plain
        set(value) {
            field = value
            scheduleHighlight(0)
        }

    /** Dipanggil saat isi berubah karena pengguna (bukan saat memuat file / undo). */
    var onUserEdit: (() -> Unit)? = null
    var onCursorMoved: (() -> Unit)? = null

    private var palette = Palette(context)
    private var highlighter = Highlighter(palette)
    var undoManager = UndoManager()

    val canUndo: Boolean get() = undoManager.canUndo
    val canRedo: Boolean get() = undoManager.canRedo

    private val gutterPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint()
    private val linePaint = Paint()
    private val currentLinePaint = Paint()

    private var internalChange = false
    private var pendingStart = 0
    private var pendingRemoved = ""
    private var gutterWidth = 0
    private var gutterDigits = 0

    private val highlightRunnable = Runnable { highlightVisible() }

    init {
        // Keadaan tiap tab dipegang oleh Activity (TabsModel), bukan oleh EditText.
        isSaveEnabled = false
        typeface = Typeface.MONOSPACE
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        setHorizontallyScrolling(true)
        isVerticalScrollBarEnabled = true
        applyColors()
        updateGutter()

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                if (internalChange) return
                pendingStart = start
                pendingRemoved = s.subSequence(start, start + count).toString()
            }

            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                if (internalChange) return
                undoManager.record(pendingStart, pendingRemoved, s.subSequence(start, start + count).toString())
            }

            override fun afterTextChanged(s: Editable) {
                if (internalChange) return
                updateGutter()
                scheduleHighlight(HIGHLIGHT_DELAY)
                onUserEdit?.invoke()
            }
        })
    }

    // ----------------------------------------------------------------- tema

    /** Dipanggil ulang saat tema terang/gelap berubah. */
    fun applyColors() {
        palette = Palette(context)
        highlighter = Highlighter(palette)
        setTextColor(palette.editorFg)
        setBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.editor_bg))
        bgPaint.color = palette.gutterBg
        linePaint.color = palette.divider
        currentLinePaint.color = palette.currentLine
        gutterPaint.color = palette.gutterFg
        highlighter.clear(text ?: return)
        scheduleHighlight(0)
        invalidate()
    }

    fun setEditorTextSize(sp: Float) {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        gutterPaint.textSize = textSize * 0.85f
        gutterDigits = 0
        updateGutter()
        scheduleHighlight(0)
    }

    fun setWrap(wrap: Boolean) {
        setHorizontallyScrolling(!wrap)
        scrollTo(0, scrollY)
        requestLayout()
        invalidate()
    }

    // ------------------------------------------------------------ memuat teks

    fun loadText(content: String) {
        internalChange = true
        setText(content)
        internalChange = false
        undoManager.clear()
        setSelection(0)
        updateGutter()
        scheduleHighlight(0)
    }

    /** Menampilkan dokumen sebuah tab lengkap dengan riwayat undo, kursor, dan posisi gulir. */
    fun showDocument(content: String, manager: UndoManager, selection: Int, scroll: Int) {
        internalChange = true
        setText(content)
        internalChange = false
        undoManager = manager
        setSelection(selection.coerceIn(0, text?.length ?: 0))
        updateGutter()
        scheduleHighlight(0)
        post { scrollTo(0, scroll) }
    }

    // --------------------------------------------------------------- undo/redo

    fun undo(): Boolean {
        val e = undoManager.popUndo() ?: return false
        applyEdit(e.start, e.added.length, e.removed)
        return true
    }

    fun redo(): Boolean {
        val e = undoManager.popRedo() ?: return false
        applyEdit(e.start, e.removed.length, e.added)
        return true
    }

    private fun applyEdit(start: Int, replaceLen: Int, with: String) {
        val t = text ?: return
        internalChange = true
        t.replace(start, (start + replaceLen).coerceAtMost(t.length), with)
        internalChange = false
        setSelection((start + with.length).coerceAtMost(t.length))
        updateGutter()
        scheduleHighlight(0)
        onUserEdit?.invoke()
    }

    // ---------------------------------------------------------- pewarnaan sintaks

    private fun scheduleHighlight(delay: Long) {
        removeCallbacks(highlightRunnable)
        if (delay <= 0) post(highlightRunnable) else postDelayed(highlightRunnable, delay)
    }

    private fun highlightVisible() {
        val t = text ?: return
        val lay = layout ?: return
        if (t.isEmpty()) return
        val firstLine = lay.getLineForVertical(scrollY)
        val lastLine = lay.getLineForVertical(scrollY + height)
        val from = lay.getLineStart((firstLine - MARGIN_LINES).coerceAtLeast(0))
        val to = lay.getLineEnd((lastLine + MARGIN_LINES).coerceAtMost(lay.lineCount - 1))
        internalChange = true
        highlighter.highlight(t, language, from, to)
        internalChange = false
    }

    override fun onScrollChanged(horiz: Int, vert: Int, oldHoriz: Int, oldVert: Int) {
        super.onScrollChanged(horiz, vert, oldHoriz, oldVert)
        if (vert != oldVert) scheduleHighlight(SCROLL_DELAY)
    }

    // --------------------------------------------------------------- nomor baris

    private fun updateGutter() {
        if (gutterPaint.textSize == 0f) gutterPaint.textSize = textSize * 0.85f
        gutterPaint.typeface = Typeface.MONOSPACE
        val lines = lineCountLogical()
        val digits = maxOf(2, lines.toString().length)
        if (digits == gutterDigits) return
        gutterDigits = digits
        gutterWidth = (gutterPaint.measureText("0") * digits + dp(20)).toInt()
        setPadding(gutterWidth + dp(8).toInt(), paddingTop, paddingRight, paddingBottom)
    }

    private fun lineCountLogical(): Int {
        val t = text ?: return 1
        var n = 1
        for (i in 0 until t.length) if (t[i] == '\n') n++
        return n
    }

    private fun dp(v: Int): Float = v * resources.displayMetrics.density

    override fun onDraw(canvas: Canvas) {
        val lay = layout
        val t = text
        if (lay != null && t != null) {
            // Sorotan baris aktif
            if (selectionStart == selectionEnd) {
                val cl = lay.getLineForOffset(selectionStart)
                val top = lay.getLineTop(cl) + totalPaddingTop
                val bottom = lay.getLineBottom(cl) + totalPaddingTop
                canvas.drawRect(scrollX.toFloat(), top.toFloat(), (scrollX + width).toFloat(), bottom.toFloat(), currentLinePaint)
            }
        }

        super.onDraw(canvas)

        if (lay == null || t == null) return
        val x0 = scrollX.toFloat()
        canvas.drawRect(x0, scrollY.toFloat(), x0 + gutterWidth, (scrollY + height).toFloat(), bgPaint)
        canvas.drawRect(x0 + gutterWidth, scrollY.toFloat(), x0 + gutterWidth + 1f, (scrollY + height).toFloat(), linePaint)

        val first = lay.getLineForVertical(scrollY)
        val last = lay.getLineForVertical(scrollY + height)
        gutterPaint.textAlign = Paint.Align.RIGHT

        // Hitung nomor logis baris pertama yang terlihat.
        var logical = 1
        val firstOffset = lay.getLineStart(first)
        for (i in 0 until firstOffset) if (t[i] == '\n') logical++

        for (line in first..last) {
            val start = lay.getLineStart(line)
            val isParagraphStart = start == 0 || t[start - 1] == '\n'
            if (isParagraphStart) {
                val baseline = lay.getLineBaseline(line) + totalPaddingTop
                canvas.drawText(logical.toString(), x0 + gutterWidth - dp(8), baseline.toFloat(), gutterPaint)
            }
            val end = lay.getLineEnd(line)
            if (end > 0 && end <= t.length && t[end - 1] == '\n') logical++
        }
    }

    // --------------------------------------------------------- auto indent & kurung

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onCursorMoved?.invoke()
        invalidate()
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        if (internalChange) return
        val t = this.text ?: return
        if (lengthBefore != 0 || lengthAfter != 1) return
        val typed = t[start]

        if (typed == '\n') {
            var ls = start
            while (ls > 0 && t[ls - 1] != '\n') ls--
            var le = ls
            while (le < start && (t[le] == ' ' || t[le] == '\t')) le++
            var indent = t.substring(ls, le)

            var p = start - 1
            while (p >= ls && (t[p] == ' ' || t[p] == '\t')) p--
            val prev = if (p >= ls) t[p] else ' '
            val opensBlock = prev == '{' || prev == '(' || prev == '[' || (prev == ':' && language.isPython)
            val unit = "    "

            val nextIdx = start + 1
            val closes = nextIdx < t.length && (t[nextIdx] == '}' || t[nextIdx] == ')' || t[nextIdx] == ']')

            internalChange = true
            try {
                if (opensBlock && closes) {
                    val ins = indent + unit + "\n" + indent
                    t.insert(start + 1, ins)
                    setSelection(start + 1 + indent.length + unit.length)
                    undoManager.record(start + 1, "", ins)
                } else {
                    if (opensBlock) indent += unit
                    if (indent.isNotEmpty()) {
                        t.insert(start + 1, indent)
                        undoManager.record(start + 1, "", indent)
                    }
                }
            } finally {
                internalChange = false
            }
        }
    }

    private fun scrollCursorIntoViewSafely() {
        // dipanggil oleh Activity setelah melompat ke baris
        bringPointIntoView(selectionStart)
    }

    fun gotoOffset(offset: Int) {
        val o = offset.coerceIn(0, text?.length ?: 0)
        requestFocus()
        setSelection(o)
        val lay = layout
        if (lay != null) {
            val line = lay.getLineForOffset(o)
            scrollTo(0, (lay.getLineTop(line) - height / 3).coerceAtLeast(0))
        }
        scrollCursorIntoViewSafely()
        scheduleHighlight(0)
    }

    private companion object {
        const val HIGHLIGHT_DELAY = 120L
        const val SCROLL_DELAY = 30L
        const val MARGIN_LINES = 40
    }
}
