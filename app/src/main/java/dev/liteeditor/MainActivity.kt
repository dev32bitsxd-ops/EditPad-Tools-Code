package dev.liteeditor

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.Chip
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var toolbar: MaterialToolbar
    private lateinit var editor: CodeEditText
    private lateinit var status: TextView
    private lateinit var emptyView: TextView
    private lateinit var chipError: Chip
    private lateinit var chipWarning: Chip
    private lateinit var chipInfo: Chip
    private lateinit var adapter: DiagAdapter

    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val worker = Executors.newSingleThreadExecutor()

    private lateinit var model: TabsModel
    private lateinit var tabContainer: LinearLayout
    private lateinit var tabScroll: HorizontalScrollView

    private val docs: ArrayList<Doc> get() = model.docs
    private val doc: Doc get() = model.docs[model.current]

    private var fontSp = 14f
    private var pendingAfterSave: (() -> Unit)? = null

    private val autoCheck = Runnable { runCheck(auto = true) }

    private val openLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadFile(uri)
    }

    private val saveAsLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val target = model.saveAsTarget
        model.saveAsTarget = null
        if (uri != null && target != null && docs.contains(target)) {
            target.uri = uri
            target.name = queryName(uri)
            if (!target.userPickedLanguage) {
                val lang = Languages.forFileName(target.name)
                if (target === doc) setLanguage(lang) else target.language = lang
            }
            writeFile(target)
        } else {
            pendingAfterSave = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(
            when (prefs.getInt(KEY_THEME, 0)) {
                1 -> AppCompatDelegate.MODE_NIGHT_NO
                2 -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            },
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        model = ViewModelProvider(this)[TabsModel::class.java]

        toolbar = findViewById(R.id.toolbar)
        editor = findViewById(R.id.editor)
        status = findViewById(R.id.status)
        emptyView = findViewById(R.id.emptyView)
        chipError = findViewById(R.id.chipError)
        chipWarning = findViewById(R.id.chipWarning)
        chipInfo = findViewById(R.id.chipInfo)
        tabContainer = findViewById(R.id.tabContainer)
        tabScroll = findViewById(R.id.tabScroll)
        findViewById<View>(R.id.btnNewTab).setOnClickListener { newTab() }

        setSupportActionBar(toolbar)

        fontSp = prefs.getFloat(KEY_FONT, 14f)
        editor.setEditorTextSize(fontSp)
        editor.setWrap(prefs.getBoolean(KEY_WRAP, false))

        setupOutputPanel()

        editor.onUserEdit = {
            if (!doc.dirty) {
                doc.dirty = true
                updateTitle()
                renderTabs()
            }
            updateStatus()
            invalidateOptionsMenu()
            editor.removeCallbacks(autoCheck)
            editor.postDelayed(autoCheck, AUTO_CHECK_DELAY)
        }
        editor.onCursorMoved = { updateStatus() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val dirtyCount = docs.count { it.dirty }
                when {
                    dirtyCount == 0 -> finish()
                    dirtyCount == 1 && doc.dirty -> confirmDiscard { finish() }
                    else -> AlertDialog.Builder(this@MainActivity)
                        .setTitle(R.string.unsaved_title)
                        .setMessage(R.string.unsaved_tabs)
                        .setPositiveButton(R.string.exit) { _, _ -> finish() }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
            }
        })

        if (docs.isEmpty()) {
            docs.add(Doc())
            model.current = 0
        }
        showCurrent()

        if (savedInstanceState == null && intent?.action == android.content.Intent.ACTION_VIEW && intent.data != null) {
            loadFile(intent.data!!)
        }
    }

    override fun onPause() {
        syncCurrent()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        syncCurrent()
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        editor.removeCallbacks(autoCheck)
        worker.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------------------------------------ panel output

    private fun setupOutputPanel() {
        adapter = DiagAdapter({ Palette(this) }) { d ->
            val limit = editor.text?.length ?: 0
            editor.gotoOffset(d.offset.coerceAtMost(limit))
        }
        val list = findViewById<RecyclerView>(R.id.outputList)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        chipError.setOnCheckedChangeListener { _, on -> adapter.setFilter(Severity.ERROR, on); updateEmpty() }
        chipWarning.setOnCheckedChangeListener { _, on -> adapter.setFilter(Severity.WARNING, on); updateEmpty() }
        chipInfo.setOnCheckedChangeListener { _, on -> adapter.setFilter(Severity.INFO, on); updateEmpty() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { setResults(doc, emptyList()) }
        updateChips()
        updateEmpty()
    }

    private fun showResults(list: List<Diagnostic>) {
        adapter.submit(list)
        updateChips()
        updateEmpty()
    }

    /** Menyimpan hasil pemeriksaan ke dokumennya; panel hanya diperbarui bila tab itu sedang aktif. */
    private fun setResults(d: Doc, list: List<Diagnostic>) {
        d.results = list
        d.checked = true
        if (d === doc) showResults(list)
    }

    private fun updateChips() {
        chipError.text = getString(R.string.chip_error, adapter.count(Severity.ERROR))
        chipWarning.text = getString(R.string.chip_warning, adapter.count(Severity.WARNING))
        chipInfo.text = getString(R.string.chip_info, adapter.count(Severity.INFO))
    }

    private fun updateEmpty() {
        emptyView.visibility = if (adapter.visibleCount == 0) View.VISIBLE else View.GONE
    }

    /** Menjalankan pemeriksaan di thread latar; hasil lama dibuang jika ada yang lebih baru. */
    private fun runCheck(auto: Boolean) {
        val content = editor.text?.toString() ?: return
        if (auto && content.length > AUTO_CHECK_MAX) return
        val d = doc
        val lang = d.language
        val token = ++d.checkToken
        try {
            worker.execute {
                val result = try {
                    Linter(content, lang).run()
                } catch (e: Exception) {
                    listOf(Diagnostic(Severity.ERROR, "Pemeriksa gagal: ${e.message}", 1, 1, 0))
                }
                runOnUiThread {
                    if (isFinishing || token != d.checkToken) return@runOnUiThread
                    setResults(d, result)
                    if (!auto) {
                        val e = result.count { it.severity == Severity.ERROR }
                        val w = result.count { it.severity == Severity.WARNING }
                        val i = result.count { it.severity == Severity.INFO }
                        Toast.makeText(this, getString(R.string.check_done, e, w, i), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Activity sedang ditutup.
        }
    }

    // -------------------------------------------------------------------- menu

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_undo)?.apply { isEnabled = editor.canUndo; icon?.alpha = if (isEnabled) 255 else 90 }
        menu.findItem(R.id.action_redo)?.apply { isEnabled = editor.canRedo; icon?.alpha = if (isEnabled) 255 else 90 }
        menu.findItem(R.id.action_close_tab)?.title = getString(if (docs.size > 1) R.string.menu_close_tab else R.string.close)
        menu.findItem(R.id.action_wrap)?.isChecked = prefs.getBoolean(KEY_WRAP, false)
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_undo -> { editor.undo(); invalidateOptionsMenu() }
            R.id.action_redo -> { editor.redo(); invalidateOptionsMenu() }
            R.id.action_check -> { hideKeyboard(); runCheck(auto = false) }
            R.id.action_new -> newTab()
            R.id.action_close_tab -> requestClose(doc)
            R.id.action_open -> openLauncher.launch(arrayOf("*/*"))
            R.id.action_save -> save()
            R.id.action_save_as -> saveAs()
            R.id.action_find -> showFindDialog()
            R.id.action_language -> showLanguageDialog()
            R.id.action_wrap -> {
                val on = !item.isChecked
                item.isChecked = on
                prefs.edit().putBoolean(KEY_WRAP, on).apply()
                editor.setWrap(on)
            }
            R.id.action_theme -> showThemeDialog()
            R.id.action_font_bigger -> changeFont(+1f)
            R.id.action_font_smaller -> changeFont(-1f)
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun changeFont(delta: Float) {
        fontSp = (fontSp + delta).coerceIn(9f, 30f)
        prefs.edit().putFloat(KEY_FONT, fontSp).apply()
        editor.setEditorTextSize(fontSp)
    }

    // ------------------------------------------------------------------- dialog

    private fun showThemeDialog() {
        val labels = arrayOf(getString(R.string.theme_system), getString(R.string.theme_light), getString(R.string.theme_dark))
        AlertDialog.Builder(this)
            .setTitle(R.string.theme_title)
            .setSingleChoiceItems(labels, prefs.getInt(KEY_THEME, 0)) { d, which ->
                prefs.edit().putInt(KEY_THEME, which).apply()
                d.dismiss()
                AppCompatDelegate.setDefaultNightMode(
                    when (which) {
                        1 -> AppCompatDelegate.MODE_NIGHT_NO
                        2 -> AppCompatDelegate.MODE_NIGHT_YES
                        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    },
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showLanguageDialog() {
        val names = Languages.all.map { it.name }.toTypedArray()
        val current = Languages.all.indexOfFirst { it.name == doc.language.name }
        AlertDialog.Builder(this)
            .setTitle(R.string.language_title)
            .setSingleChoiceItems(names, current) { d, which ->
                doc.userPickedLanguage = true
                setLanguage(Languages.all[which])
                d.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun setLanguage(lang: Language) {
        doc.language = lang
        editor.language = lang
        updateStatus()
        editor.removeCallbacks(autoCheck)
        editor.postDelayed(autoCheck, 300)
    }

    private fun showFindDialog() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val find = EditText(this).apply { hint = getString(R.string.find_hint); setSingleLine() }
        val repl = EditText(this).apply { hint = getString(R.string.replace_hint); setSingleLine() }
        box.addView(find)
        box.addView(repl)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.menu_find)
            .setView(box)
            .setPositiveButton(R.string.find_next, null)
            .setNeutralButton(R.string.replace_one, null)
            .setNegativeButton(R.string.replace_all, null)
            .create()
        dialog.show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!findNext(find.text.toString())) toast(R.string.not_found)
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val q = find.text.toString()
            val t = editor.text ?: return@setOnClickListener
            val s = editor.selectionStart
            val e = editor.selectionEnd
            if (q.isNotEmpty() && s != e && t.substring(s, e).equals(q, ignoreCase = true)) {
                t.replace(s, e, repl.text.toString())
            }
            if (!findNext(q)) toast(R.string.not_found)
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            val q = find.text.toString()
            val t = editor.text ?: return@setOnClickListener
            if (q.isEmpty()) return@setOnClickListener
            val replacement = repl.text.toString()
            var n = 0
            var from = 0
            val full = t.toString()
            val sb = StringBuilder(full.length)
            while (true) {
                val idx = full.indexOf(q, from, ignoreCase = true)
                if (idx < 0) break
                sb.append(full, from, idx).append(replacement)
                from = idx + q.length
                n++
            }
            if (n > 0) {
                sb.append(full, from, full.length)
                t.replace(0, t.length, sb.toString())
            }
            Toast.makeText(this, getString(R.string.replaced_count, n), Toast.LENGTH_SHORT).show()
        }
    }

    private fun findNext(query: String): Boolean {
        if (query.isEmpty()) return false
        val t = editor.text?.toString() ?: return false
        var idx = t.indexOf(query, editor.selectionEnd, ignoreCase = true)
        if (idx < 0) idx = t.indexOf(query, 0, ignoreCase = true)
        if (idx < 0) return false
        editor.gotoOffset(idx)
        editor.setSelection(idx, idx + query.length)
        return true
    }

    private fun confirmDiscard(proceed: () -> Unit) {
        if (!doc.dirty) {
            proceed()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.unsaved_title)
            .setMessage(R.string.unsaved_message)
            .setPositiveButton(R.string.save) { _, _ ->
                pendingAfterSave = proceed
                save()
            }
            .setNegativeButton(R.string.discard) { _, _ -> proceed() }
            .setNeutralButton(R.string.cancel, null)
            .show()
    }

    // --------------------------------------------------------------------- file

    private fun loadFile(uri: Uri) {
        val existing = docs.indexOfFirst { it.uri == uri }
        if (existing >= 0) {
            selectTab(existing)
            return
        }
        val name = queryName(uri)
        try {
            worker.execute {
                val result = runCatching {
                    contentResolver.openInputStream(uri)!!.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > MAX_FILE_BYTES) throw FileTooLarge()
                        }
                        out.toString("UTF-8")
                    }
                }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    result.onSuccess { content ->
                        syncCurrent()
                        val fresh = Doc(uri, name, content, Languages.forFileName(name))
                        // Tab kosong yang belum dipakai diganti, bukan ditumpuk.
                        if (doc.uri == null && !doc.dirty && doc.text.isEmpty()) {
                            docs[model.current] = fresh
                        } else {
                            docs.add(fresh)
                            model.current = docs.size - 1
                        }
                        showCurrent()
                    }.onFailure { e ->
                        val msg = if (e is FileTooLarge) getString(R.string.file_too_large) else getString(R.string.open_failed, e.message ?: "?")
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    private class FileTooLarge : RuntimeException()

    private fun save() {
        val d = doc
        if (d.uri == null) saveAs() else writeFile(d)
    }

    private fun saveAs() {
        model.saveAsTarget = doc
        saveAsLauncher.launch(doc.name ?: "untitled.txt")
    }

    private fun textOf(d: Doc): String = if (d === doc) editor.text?.toString() ?: "" else d.text

    private fun writeFile(d: Doc) {
        val uri = d.uri ?: return
        val content = textOf(d)
        try {
            worker.execute {
                val result = runCatching {
                    contentResolver.openOutputStream(uri, "wt")!!.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    result.onSuccess {
                        d.dirty = false
                        renderTabs()
                        updateTitle()
                        toast(R.string.saved)
                        val next = pendingAfterSave
                        pendingAfterSave = null
                        next?.invoke()
                    }.onFailure { e ->
                        pendingAfterSave = null
                        Toast.makeText(this, getString(R.string.save_failed, e.message ?: "?"), Toast.LENGTH_LONG).show()
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    private fun queryName(uri: Uri): String? {
        if (uri.scheme == "content") {
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) return c.getString(0)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    // --------------------------------------------------------------------- tab

    /** Menyalin keadaan editor (teks, kursor, gulir) ke dokumen aktif sebelum berpindah. */
    private fun syncCurrent() {
        if (!::model.isInitialized || docs.isEmpty()) return
        val d = doc
        d.text = editor.text?.toString() ?: ""
        d.selection = editor.selectionStart.coerceAtLeast(0)
        d.scrollY = editor.scrollY
    }

    /** Menampilkan dokumen aktif di editor, panel output, judul, dan deretan tab. */
    private fun showCurrent() {
        val d = doc
        editor.removeCallbacks(autoCheck)
        editor.language = d.language
        editor.showDocument(d.text, d.undo, d.selection, d.scrollY)
        showResults(d.results)
        renderTabs()
        updateTitle()
        updateStatus()
        invalidateOptionsMenu()
        if (!d.checked) editor.postDelayed(autoCheck, 300)
    }

    private fun selectTab(index: Int) {
        if (index == model.current || index !in docs.indices) return
        syncCurrent()
        model.current = index
        showCurrent()
    }

    private fun newTab() {
        syncCurrent()
        docs.add(Doc())
        model.current = docs.size - 1
        showCurrent()
    }

    private fun requestClose(d: Doc) {
        val i = docs.indexOf(d)
        if (i < 0) return
        selectTab(i)
        confirmDiscard { removeDoc(d) }
    }

    private fun removeDoc(d: Doc) {
        val i = docs.indexOf(d)
        if (i < 0) return
        syncCurrent()
        docs.removeAt(i)
        when {
            docs.isEmpty() -> {
                docs.add(Doc())
                model.current = 0
            }
            i < model.current -> model.current -= 1
            i == model.current -> model.current = minOf(i, docs.size - 1)
        }
        showCurrent()
    }

    private fun renderTabs() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val colorBg = ContextCompat.getColor(this, R.color.editor_bg)
        val colorBar = ContextCompat.getColor(this, R.color.gutter_bg)
        val colorFg = ContextCompat.getColor(this, R.color.editor_fg)
        val colorDim = ContextCompat.getColor(this, R.color.gutter_fg)
        val colorAccent = ContextCompat.getColor(this, R.color.primary)

        tabContainer.removeAllViews()
        var selectedView: View? = null
        docs.forEachIndexed { index, d ->
            val selected = index == model.current
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(if (selected) colorBg else colorBar)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
                setOnClickListener { selectTab(index) }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(2), 0)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 0, 1f)
            }
            val label = TextView(this).apply {
                text = (if (d.dirty) "● " else "") + (d.name ?: getString(R.string.untitled))
                textSize = 13f
                maxWidth = dp(150)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MIDDLE
                setTextColor(if (selected) colorFg else colorDim)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            }
            val close = TextView(this).apply {
                text = "✕"
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, dp(10), 0)
                contentDescription = getString(R.string.menu_close_tab)
                setTextColor(colorDim)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
                setOnClickListener { requestClose(d) }
            }
            row.addView(label)
            row.addView(close)
            val indicator = View(this).apply {
                setBackgroundColor(if (selected) colorAccent else android.graphics.Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2))
            }
            tab.addView(row)
            tab.addView(indicator)
            tabContainer.addView(tab)
            if (selected) selectedView = tab
        }
        selectedView?.let { v ->
            tabScroll.post { tabScroll.smoothScrollTo((v.left - dp(24)).coerceAtLeast(0), 0) }
        }
    }

    // ---------------------------------------------------------------------- UI

    private fun updateTitle() {
        val name = doc.name ?: getString(R.string.untitled)
        toolbar.title = (if (doc.dirty) "● " else "") + name
        toolbar.subtitle = doc.language.name
    }

    private fun updateStatus() {
        val t = editor.text
        val pos = editor.selectionStart.coerceAtLeast(0)
        var line = 1
        var col = 1
        if (t != null) {
            val upto = pos.coerceAtMost(t.length)
            for (i in 0 until upto) {
                if (t[i] == '\n') {
                    line++
                    col = 1
                } else col++
            }
        }
        status.text = getString(R.string.status_format, line, col, doc.language.name)
        toolbar.subtitle = doc.language.name
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(editor.windowToken, 0)
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_FONT = "font"
        const val KEY_WRAP = "wrap"
        const val MAX_FILE_BYTES = 5 * 1024 * 1024
        const val AUTO_CHECK_DELAY = 1500L
        const val AUTO_CHECK_MAX = 300_000
    }
}
