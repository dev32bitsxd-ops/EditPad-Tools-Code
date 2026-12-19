package dev.liteeditor

import android.net.Uri
import androidx.lifecycle.ViewModel

/** Satu dokumen (satu tab) beserta seluruh keadaannya: teks, kursor, undo, hasil output. */
class Doc(
    var uri: Uri? = null,
    var name: String? = null,
    var text: String = "",
    var language: Language = Languages.plain,
) {
    var dirty = false
    var userPickedLanguage = false
    var selection = 0
    var scrollY = 0
    var undo = UndoManager()
    var results: List<Diagnostic> = emptyList()
    var checked = false
    var checkToken = 0
}

/** Menyimpan daftar tab agar selamat dari rotasi layar / ganti tema. */
class TabsModel : ViewModel() {
    val docs = ArrayList<Doc>()
    var current = 0
    var saveAsTarget: Doc? = null
}
