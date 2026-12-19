package dev.liteeditor

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Menampilkan daftar error/warning/info pada panel output. */
class DiagAdapter(
    private val palette: () -> Palette,
    private val onClick: (Diagnostic) -> Unit,
) : RecyclerView.Adapter<DiagAdapter.VH>() {

    private var all: List<Diagnostic> = emptyList()
    private var shown: List<Diagnostic> = emptyList()
    private val enabled = booleanArrayOf(true, true, true) // ERROR, WARNING, INFO

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val severity: TextView = v.findViewById(R.id.severity)
        val message: TextView = v.findViewById(R.id.message)
        val location: TextView = v.findViewById(R.id.location)
    }

    fun submit(list: List<Diagnostic>) {
        all = list
        refilter()
    }

    fun setFilter(severity: Severity, on: Boolean) {
        enabled[severity.ordinal] = on
        refilter()
    }

    fun count(severity: Severity): Int = all.count { it.severity == severity }

    val visibleCount: Int get() = shown.size

    @Suppress("NotifyDataSetChanged")
    private fun refilter() {
        shown = all.filter { enabled[it.severity.ordinal] }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_diag, parent, false))

    override fun getItemCount(): Int = shown.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val d = shown[position]
        val p = palette()
        holder.severity.text = d.severity.label
        holder.severity.setTextColor(
            when (d.severity) {
                Severity.ERROR -> p.error
                Severity.WARNING -> p.warning
                Severity.INFO -> p.info
            },
        )
        holder.message.text = d.message
        holder.location.text = holder.itemView.context.getString(R.string.line_label, d.line, d.column)
        holder.itemView.setOnClickListener { onClick(d) }
    }
}
