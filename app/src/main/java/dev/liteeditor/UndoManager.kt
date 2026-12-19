package dev.liteeditor

/**
 * Riwayat undo/redo berbasis selisih (hanya menyimpan bagian teks yang berubah),
 * sehingga hemat memori. Pengetikan beruntun digabung menjadi satu langkah.
 */
class UndoManager(private val maxSteps: Int = 300) {

    class Edit(val start: Int, val removed: String, val added: String, val time: Long)

    private val undoStack = ArrayList<Edit>()
    private val redoStack = ArrayList<Edit>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    fun record(start: Int, removed: String, added: String) {
        if (removed.isEmpty() && added.isEmpty()) return
        redoStack.clear()
        val now = System.currentTimeMillis()

        val last = undoStack.lastOrNull()
        if (last != null && now - last.time < MERGE_MS) {
            val typed = removed.isEmpty() && added.length == 1 && last.removed.isEmpty() &&
                added[0] != '\n' && start == last.start + last.added.length
            val deleted = added.isEmpty() && removed.length == 1 && last.added.isEmpty() &&
                start + 1 == last.start
            if (typed) {
                undoStack[undoStack.size - 1] = Edit(last.start, "", last.added + added, now)
                return
            }
            if (deleted) {
                undoStack[undoStack.size - 1] = Edit(start, removed + last.removed, "", now)
                return
            }
        }

        undoStack.add(Edit(start, removed, added, now))
        if (undoStack.size > maxSteps) undoStack.removeAt(0)
    }

    fun popUndo(): Edit? {
        if (undoStack.isEmpty()) return null
        val e = undoStack.removeAt(undoStack.size - 1)
        redoStack.add(e)
        return e
    }

    fun popRedo(): Edit? {
        if (redoStack.isEmpty()) return null
        val e = redoStack.removeAt(redoStack.size - 1)
        undoStack.add(e)
        return e
    }

    private companion object {
        const val MERGE_MS = 1000L
    }
}
