package app.orgcards.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import app.orgcards.R
import app.orgcards.data.Note
import app.orgcards.org.OrgRenderer
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator

sealed class Row {
    data class Header(val text: String) : Row()
    data class Card(val note: Note) : Row()
}

class NotesAdapter(
    private val renderer: OrgRenderer,
    private val onClick: (Note) -> Unit,
    private val onLongClick: (Note) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    var rows: List<Row> = emptyList()
        set(value) {
            field = value
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
        }

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1

    override fun getItemId(position: Int) = when (val r = rows[position]) {
        is Row.Header -> r.text.hashCode().toLong()
        is Row.Card -> r.note.id.hashCode().toLong()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return if (viewType == 0) HeaderVH(inf.inflate(R.layout.item_header, parent, false))
        else CardVH(inf.inflate(R.layout.item_note, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val r = rows[position]) {
            is Row.Header -> {
                (holder.itemView.layoutParams as? StaggeredGridLayoutManager.LayoutParams)?.isFullSpan = true
                (holder as HeaderVH).text.text = r.text
            }
            is Row.Card -> (holder as CardVH).bind(r.note)
        }
    }

    private class HeaderVH(v: View) : RecyclerView.ViewHolder(v) {
        val text: TextView = v as TextView
    }

    private inner class CardVH(v: View) : RecyclerView.ViewHolder(v) {
        val card: MaterialCardView = v.findViewById(R.id.card)
        val spine: View = v.findViewById(R.id.spine)
        val title: TextView = v.findViewById(R.id.title)
        val pin: ImageView = v.findViewById(R.id.pin)
        val body: TextView = v.findViewById(R.id.body)
        val progressRow: LinearLayout = v.findViewById(R.id.progress_row)
        val progress: LinearProgressIndicator = v.findViewById(R.id.progress)
        val progressLabel: TextView = v.findViewById(R.id.progress_label)
        val tags: TextView = v.findViewById(R.id.tags)

        fun bind(n: Note) {
            (itemView.layoutParams as? StaggeredGridLayoutManager.LayoutParams)?.isFullSpan = false
            val ctx = itemView.context
            card.clipToOutline = true
            card.setCardBackgroundColor(ctx.cardColor(n.color))
            spine.setBackgroundColor(ctx.spineColor(n.color, card))
            title.text = n.title
            title.visibility = if (n.title.isBlank()) View.GONE else View.VISIBLE
            pin.visibility = if (n.pinned) View.VISIBLE else View.GONE

            val preview = renderer.render(n.body, maxChars = 700)
            body.text = preview
            body.visibility = if (preview.isEmpty()) View.GONE else View.VISIBLE

            val (done, total) = n.checkboxes
            val todos = n.openTodos
            if (total > 0 || todos > 0) {
                progressRow.visibility = View.VISIBLE
                progress.visibility = if (total > 0) View.VISIBLE else View.GONE
                progress.max = total.coerceAtLeast(1)
                progress.progress = done
                progress.setIndicatorColor(ctx.spineColor(n.color, card))
                progressLabel.text = buildList {
                    if (total > 0) add("$done/$total")
                    if (todos > 0) add("$todos TODO")
                }.joinToString(" · ")
            } else progressRow.visibility = View.GONE

            val all = n.allTags
            tags.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
            tags.text = all.joinToString("  ") { "#$it" }

            card.setOnClickListener { onClick(n) }
            card.setOnLongClickListener { onLongClick(n); true }
        }
    }
}
