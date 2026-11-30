package app.orgcards.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.orgcards.R
import app.orgcards.data.NoteColor
import app.orgcards.data.OrgFile
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Pads [root] so content stays clear of the status/navigation bars and the keyboard. */
fun applyInsets(root: View) {
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
        val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
        v.setPadding(b.left, b.top, b.right, b.bottom)
        WindowInsetsCompat.CONSUMED
    }
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun NoteColor.colorRes() = when (this) {
    NoteColor.DEFAULT -> R.color.card_default
    NoteColor.CLAY -> R.color.card_clay
    NoteColor.AMBER -> R.color.card_amber
    NoteColor.BUTTER -> R.color.card_butter
    NoteColor.SAGE -> R.color.card_sage
    NoteColor.TEAL -> R.color.card_teal
    NoteColor.SKY -> R.color.card_sky
    NoteColor.IRIS -> R.color.card_iris
    NoteColor.ROSE -> R.color.card_rose
    NoteColor.STONE -> R.color.card_stone
}

fun Context.cardColor(c: NoteColor) = ContextCompat.getColor(this, c.colorRes())

/** A deeper shade of the card colour for the spine at the top of each card. */
fun Context.spineColor(c: NoteColor, anchor: View): Int {
    val base = cardColor(c)
    if (c == NoteColor.DEFAULT) return MaterialColors.getColor(anchor, androidx.appcompat.R.attr.colorPrimary)
    val ink = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorOnSurface)
    return ColorUtils.blendARGB(base, ink, 0.28f)
}

/** Bottom sheet with a row of colour swatches. */
fun Context.pickColor(current: NoteColor, onPick: (NoteColor) -> Unit) {
    val dialog = BottomSheetDialog(this)
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(24), dp(12), dp(32))
    }
    val outline = MaterialColors.getColor(row, com.google.android.material.R.attr.colorOutline)
    val selected = MaterialColors.getColor(row, androidx.appcompat.R.attr.colorPrimary)
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    var line = row
    NoteColor.entries.forEachIndexed { i, c ->
        if (i == 5) {
            grid.addView(line)
            line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), dp(32))
            }
        }
        val swatch = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(cardColor(c))
                if (c == current) setStroke(dp(3), selected) else setStroke(dp(1), outline)
            }
            contentDescription = c.key
            setOnClickListener { onPick(c); dialog.dismiss() }
        }
        val holder = FrameLayout(this).apply { setPadding(dp(8), 0, dp(8), 0) }
        holder.addView(swatch, FrameLayout.LayoutParams(dp(44), dp(44)))
        line.addView(holder)
    }
    grid.addView(line)
    dialog.setContentView(grid)
    dialog.show()
}

/** Simple tag editor: a text field with the note's file tags. */
fun Context.editTags(current: List<String>, onDone: (List<String>) -> Unit) {
    val input = EditText(this).apply {
        setText(current.joinToString(" "))
        hint = getString(R.string.tags_hint)
        setSingleLine()
        setSelection(text.length)
    }
    val box = FrameLayout(this).apply {
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(input)
    }
    MaterialAlertDialogBuilder(this)
        .setTitle(R.string.tags)
        .setView(box)
        .setPositiveButton(R.string.ok) { _, _ -> onDone(OrgFile.parseTags(input.text.toString())) }
        .setNegativeButton(R.string.cancel, null)
        .show()
}
